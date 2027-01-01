package com.circleup.expense_service.service;

import java.time.LocalDateTime;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import com.circleup.expense_service.dto.SettlementRequest;
import com.circleup.expense_service.dto.SettlementResponse;
import com.circleup.expense_service.enums.SettlementStatus;
import com.circleup.expense_service.exception.IdempotencyKeyReusedException;
import com.circleup.expense_service.exception.SettlementNotFoundException;
import com.circleup.expense_service.exception.SettlementStateConflictException;
import com.circleup.expense_service.model.Settlement;
import com.circleup.expense_service.repository.SettlementRepository;
import com.circleup.expense_service.util.Money;

// Persistence and settlement rules only. The group-membership check for new settlements is in
// SettlementAccessService, which calls group-service outside these transactions.
@Service
public class SettlementService {

    private final SettlementRepository settlementRepository;

    public SettlementService(SettlementRepository settlementRepository) {
        this.settlementRepository = settlementRepository;
    }

    @Transactional
    public SettlementResponse createSettlement(SettlementRequest request) {
        return recordSettlement(request, null).settlement();
    }

    /**
     * Records a payment, at most once per Idempotency-Key in a group.
     *
     * <p>Without a key, every call records a new payment. With a key, the first call records it and
     * any later call with the same key gets that same payment back ({@code replayed}), so a request
     * retried after a lost answer never pays twice. The same key with a different payer, receiver or
     * amount is refused with {@link IdempotencyKeyReusedException}.
     *
     * <p>Two copies arriving at the same moment can both find no earlier payment; the database's
     * unique (group_id, idempotency_key) pair then refuses the second one with a
     * DataIntegrityViolationException, which SettlementAccessService answers with
     * {@link #findRecorded}.
     */
    @Transactional
    public RecordedSettlement recordSettlement(SettlementRequest request, String idempotencyKey) {
        validate(request);

        if (idempotencyKey != null) {
            Optional<RecordedSettlement> earlier = replay(request, idempotencyKey);
            if (earlier.isPresent()) {
                return earlier.get();
            }
        }

        Settlement settlement = new Settlement();
        settlement.setSettlementId(UUID.randomUUID().toString());
        settlement.setGroupId(request.getGroupId());
        settlement.setPaidBy(request.getPaidBy());
        settlement.setPaidTo(request.getPaidTo());
        settlement.setAmount(request.getAmount());
        settlement.setStatus(SettlementStatus.PENDING);
        settlement.setCreatedAt(LocalDateTime.now());
        settlement.setIdempotencyKey(idempotencyKey);

        if (idempotencyKey == null) {
            settlementRepository.save(settlement);
        } else {
            // Written now rather than at commit, so a clash on the key is reported from this call
            settlementRepository.saveAndFlush(settlement);
        }

        return new RecordedSettlement(convertToResponse(settlement), false);
    }

    /** The payment this key already recorded, in a fresh read, after a clash on the unique key. */
    @Transactional(readOnly = true)
    public Optional<RecordedSettlement> findRecorded(SettlementRequest request, String idempotencyKey) {
        return replay(request, idempotencyKey);
    }

    private Optional<RecordedSettlement> replay(SettlementRequest request, String idempotencyKey) {
        return settlementRepository.findByGroupIdAndIdempotencyKey(request.getGroupId(), idempotencyKey)
                .map(earlier -> {
                    if (!isSamePayment(earlier, request)) {
                        throw new IdempotencyKeyReusedException();
                    }
                    // A cancelled attempt is never handed back as if it were a new one
                    if (earlier.getStatus() == SettlementStatus.CANCELLED) {
                        throw new SettlementStateConflictException(
                                "This payment attempt was cancelled. Start a new attempt with a new Idempotency-Key.");
                    }
                    return new RecordedSettlement(convertToResponse(earlier), true);
                });
    }

    private static boolean isSamePayment(Settlement earlier, SettlementRequest request) {
        return earlier.getPaidBy().equals(request.getPaidBy())
                && earlier.getPaidTo().equals(request.getPaidTo())
                && earlier.getAmount().compareTo(request.getAmount()) == 0;
    }

    private static void validate(SettlementRequest request) {

        if (request.getAmount() == null ||
                request.getAmount().compareTo(java.math.BigDecimal.ZERO) <= 0) {
            throw new IllegalArgumentException("Settlement amount must be greater than zero");
        }

        if (!Money.hasAtMostTwoDecimals(request.getAmount())) {
            throw new IllegalArgumentException("Settlement amount must have at most 2 decimal places");
        }

        if (!StringUtils.hasText(request.getGroupId()) ||
                !StringUtils.hasText(request.getPaidBy()) ||
                !StringUtils.hasText(request.getPaidTo())) {
            throw new IllegalArgumentException("Group ID, payer and receiver are required");
        }

        if (request.getPaidBy().equals(request.getPaidTo())) {
            throw new IllegalArgumentException("Payer and receiver cannot be the same");
        }
    }

    @Transactional(readOnly = true)
    public SettlementResponse getSettlementById(String settlementId) {

        Settlement settlement = settlementRepository.findById(settlementId)
                .orElseThrow(() ->
                        new SettlementNotFoundException("Settlement not found"));

        return convertToResponse(settlement);
    }

    // One page of a group's settlement history. Paging, sorting and totals come from the database.
    @Transactional(readOnly = true)
    public Page<SettlementResponse> getGroupSettlements(String groupId, Pageable pageable) {

        return settlementRepository.findByGroupId(groupId, pageable)
                .map(this::convertToResponse);
    }

    /**
     * Moves a payment to {@code target}: PENDING -> CLAIMED, CLAIMED -> SETTLED or CLAIMED -> CANCELLED.
     * Who may ask is checked by SettlementAccessService before this is called.
     *
     * <p>The row is locked while it is checked and changed, so when two requests arrive together
     * only one of them makes the change. Asking for the status it already has changes nothing and
     * answers {@code changed=false} (an earlier COMPLETED payment counts as SETTLED), so a retried
     * request succeeds without anything being announced twice. Every other move, such as settling
     * a payment nobody marked as paid or reopening a cancelled one, is refused.
     *
     * @throws IllegalArgumentException          target is not CLAIMED, SETTLED or CANCELLED
     * @throws SettlementNotFoundException       no such settlement
     * @throws SettlementStateConflictException the payment's status does not allow this move
     */
    @Transactional
    public StatusChange changeStatus(String settlementId, SettlementStatus target) {

        SettlementStatus required = requiredStatusFor(target);

        Settlement settlement = settlementRepository.findByIdForUpdate(settlementId)
                .orElseThrow(() ->
                        new SettlementNotFoundException("Settlement not found"));

        SettlementStatus current = settlement.getStatus();
        if (current == target || (target == SettlementStatus.SETTLED && current.isSettled())) {
            return new StatusChange(convertToResponse(settlement), false);
        }
        if (current != required) {
            throw new SettlementStateConflictException(
                    "This payment " + describe(current) + ", so it can't be " + describeAction(target) + ".");
        }

        settlement.setStatus(target);
        settlementRepository.save(settlement);

        return new StatusChange(convertToResponse(settlement), true);
    }

    /**
     * The status a payment must have to move to {@code target}.
     *
     * @throws IllegalArgumentException for any target other than CLAIMED, SETTLED or CANCELLED
     */
    public static SettlementStatus requiredStatusFor(SettlementStatus target) {
        if (target == null) {
            throw new IllegalArgumentException("Settlement status is required");
        }
        return switch (target) {
            case CLAIMED -> SettlementStatus.PENDING;
            case SETTLED, CANCELLED -> SettlementStatus.CLAIMED;
            default -> throw new IllegalArgumentException(
                    "A settlement can only be marked as CLAIMED, SETTLED or CANCELLED");
        };
    }

    private static String describe(SettlementStatus status) {
        return switch (status) {
            case PENDING -> "hasn't been marked as paid yet";
            case CLAIMED -> "is waiting for the receiver to confirm it";
            case SETTLED, COMPLETED -> "is already settled";
            case CANCELLED -> "was cancelled";
        };
    }

    private static String describeAction(SettlementStatus target) {
        return switch (target) {
            case CLAIMED -> "marked as paid";
            case SETTLED -> "confirmed as received";
            default -> "cancelled";
        };
    }

    private SettlementResponse convertToResponse(Settlement settlement) {

        SettlementResponse response = new SettlementResponse();

        response.setSettlementId(settlement.getSettlementId());
        response.setGroupId(settlement.getGroupId());
        response.setPaidBy(settlement.getPaidBy());
        response.setPaidTo(settlement.getPaidTo());
        response.setAmount(settlement.getAmount());
        response.setStatus(settlement.getStatus());
        response.setCreatedAt(settlement.getCreatedAt());

        return response;
    }
}
