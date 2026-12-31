package com.circleup.expense_service.service;

import java.util.regex.Pattern;

import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;

import com.circleup.expense_service.dto.SettlementRequest;
import com.circleup.expense_service.dto.SettlementResponse;
import com.circleup.expense_service.enums.SettlementStatus;
import com.circleup.expense_service.exception.GroupNotAccessibleException;
import com.circleup.expense_service.exception.OperationNotPermittedException;
import com.circleup.expense_service.exception.SettlementNotFoundException;
import com.circleup.expense_service.group.GroupAccess;
import com.circleup.expense_service.group.GroupView;
import com.circleup.expense_service.security.Caller;
import com.circleup.expense_service.util.Uuids;

/**
 * Settlements and group-service:
 * <ul>
 * <li>create (start a payment attempt): the caller must be the payer, and the payer and the
 * receiver must both be members of the group, so a payment can never bring an outsider into the
 * group's balances. The attempt starts as PENDING.</li>
 * <li>read (one settlement, group history): group members only. One settlement of another
 * group answers 404 Settlement not found; another group's history answers 404 Group not found.
 * Legacy settlements (group ID not a UUID) cannot be checked, so they are treated as missing;
 * a non-UUID group ID in a history request answers 400.</li>
 * <li>status changes: only the payer can claim (PENDING -> CLAIMED); only the receiver can
 * confirm (CLAIMED -> SETTLED) or cancel (CLAIMED -> CANCELLED); 403 for anyone else. Membership
 * is checked first, the same way as reading it (404 Settlement not found otherwise); the status
 * rules stay in SettlementService</li>
 * </ul>
 *
 * <p>Not transactional on purpose: group-service is asked first, outside any transaction, and
 * only then does SettlementService open its own.
 */
@Service
public class SettlementAccessService {

    private static final String SETTLEMENT_NOT_FOUND = "Settlement not found";

    // A UUID from crypto.randomUUID() fits; so does any other short random text
    private static final Pattern IDEMPOTENCY_KEY = Pattern.compile("[A-Za-z0-9_-]{1,100}");

    private final SettlementService settlementService;
    private final GroupAccess groupAccess;
    private final NotificationClient notificationClient;

    public SettlementAccessService(SettlementService settlementService, GroupAccess groupAccess,
            NotificationClient notificationClient) {
        this.settlementService = settlementService;
        this.groupAccess = groupAccess;
        this.notificationClient = notificationClient;
    }

    public SettlementResponse createSettlement(SettlementRequest request, Caller caller) {
        checkPaymentCanBeRecorded(request, caller);
        return settlementService.createSettlement(request);
    }

    /**
     * Like {@link #createSettlement}, with an Idempotency-Key: the same key records the payment only
     * once. Membership is checked first every time, so only members of the group can get a recorded
     * payment back by its key.
     */
    public RecordedSettlement recordSettlement(SettlementRequest request, String idempotencyKey, Caller caller) {
        if (idempotencyKey == null || !IDEMPOTENCY_KEY.matcher(idempotencyKey).matches()) {
            throw new IllegalArgumentException(
                    "Idempotency-Key must be 1 to 100 letters, digits, '-' or '_'");
        }
        checkPaymentCanBeRecorded(request, caller);
        try {
            return settlementService.recordSettlement(request, idempotencyKey);
        } catch (DataIntegrityViolationException clash) {
            // Another copy of this request was saved a moment ago: answer with that payment
            return settlementService.findRecorded(request, idempotencyKey).orElseThrow(() -> clash);
        }
    }

    private void checkPaymentCanBeRecorded(SettlementRequest request, Caller caller) {
        request.setGroupId(Uuids.normalize(request.getGroupId()));
        request.setPaidBy(Uuids.normalize(request.getPaidBy()));
        request.setPaidTo(Uuids.normalize(request.getPaidTo()));

        GroupView group = groupAccess.requireMembership(request.getGroupId(), caller);

        // Only the payer moves an attempt forward, so only the payer starts one
        if (!caller.userId().toString().equals(request.getPaidBy())) {
            throw new OperationNotPermittedException("Only the payer can start a payment");
        }
        if (!GroupAccess.isMember(group, request.getPaidBy())) {
            throw new IllegalArgumentException("The payer must be a member of the group");
        }
        if (!GroupAccess.isMember(group, request.getPaidTo())) {
            throw new IllegalArgumentException("The receiver must be a member of the group");
        }
    }

    // The settlement is loaded (in its own read-only transaction) before group-service is asked,
    // and only returned once the caller's membership of its group is confirmed.
    public SettlementResponse getSettlementById(String settlementId, Caller caller) {
        SettlementResponse settlement = settlementService.getSettlementById(settlementId);
        requireSettlementGroup(settlement, caller);
        return settlement;
    }

    // The settlement's group, if the caller is a member of it; 404 Settlement not found otherwise
    private GroupView requireSettlementGroup(SettlementResponse settlement, Caller caller) {
        if (Uuids.isLegacyGroupId(settlement.getGroupId())) {
            throw new SettlementNotFoundException(SETTLEMENT_NOT_FOUND);
        }
        try {
            return groupAccess.requireMembership(settlement.getGroupId(), caller);
        } catch (GroupNotAccessibleException e) {
            throw new SettlementNotFoundException(SETTLEMENT_NOT_FOUND);
        }
    }

    // The payer claims; the receiver confirms or cancels
    private static void requireRoleFor(SettlementStatus target, SettlementResponse settlement, Caller caller) {
        String callerId = caller.userId().toString();
        if (target == SettlementStatus.CLAIMED) {
            if (!callerId.equals(settlement.getPaidBy())) {
                throw new OperationNotPermittedException("Only the payer can mark this payment as paid");
            }
        } else if (!callerId.equals(settlement.getPaidTo())) {
            throw new OperationNotPermittedException(target == SettlementStatus.SETTLED
                    ? "Only the receiver can confirm this payment"
                    : "Only the receiver can cancel this payment");
        }
    }

    public Page<SettlementResponse> getGroupSettlements(String groupId, Pageable pageable, Caller caller) {
        return settlementService.getGroupSettlements(
                groupAccess.requireMemberGroupId(groupId, caller), pageable);
    }

    /** The payer says they have paid: PENDING -> CLAIMED. The receiver is notified. */
    public SettlementResponse claimPayment(String settlementId, Caller caller) {
        return changeStatus(settlementId, SettlementStatus.CLAIMED, caller);
    }

    /** The receiver confirms the money arrived: CLAIMED -> SETTLED. Nobody is notified. */
    public SettlementResponse confirmPayment(String settlementId, Caller caller) {
        return changeStatus(settlementId, SettlementStatus.SETTLED, caller);
    }

    /** The receiver did not get the money: CLAIMED -> CANCELLED. The payer is notified. */
    public SettlementResponse cancelPayment(String settlementId, Caller caller) {
        return changeStatus(settlementId, SettlementStatus.CANCELLED, caller);
    }

    /**
     * The same changes through the older PATCH .../status?status= route: CLAIMED, SETTLED or
     * CANCELLED. COMPLETED, the value earlier clients send, means SETTLED; any other value is 400.
     */
    public SettlementResponse updateSettlementStatus(String settlementId, SettlementStatus status, Caller caller) {
        return changeStatus(settlementId, status == SettlementStatus.COMPLETED ? SettlementStatus.SETTLED : status,
                caller);
    }

    // The requested status is checked first (400), then membership, outside any transaction, by
    // reading the settlement as the caller (404), then the caller's role (403). Only then does
    // SettlementService open its own transaction, lock the row and change the status.
    // A settlement's group, payer and receiver never change, so nothing needs re-checking inside that transaction.
    // A notification is sent only by the request that made the change, after it is committed;
    // repeating the request, or a refused change, notifies nobody.
    private SettlementResponse changeStatus(String settlementId, SettlementStatus target, Caller caller) {
        SettlementService.requiredStatusFor(target);
        SettlementResponse settlement = settlementService.getSettlementById(settlementId);
        GroupView group = requireSettlementGroup(settlement, caller);
        requireRoleFor(target, settlement, caller);

        StatusChange change = settlementService.changeStatus(settlementId, target);
        if (change.changed()) {
            if (target == SettlementStatus.CLAIMED) {
                notificationClient.paymentClaimed(change.settlement(), group, caller);
            } else if (target == SettlementStatus.CANCELLED) {
                notificationClient.paymentCancelled(change.settlement(), group, caller);
            }
        }
        return change.settlement();
    }
}
