package com.circleup.expense_service.service;

import java.time.LocalDateTime;
import java.util.UUID;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import com.circleup.expense_service.dto.SettlementRequest;
import com.circleup.expense_service.dto.SettlementResponse;
import com.circleup.expense_service.enums.SettlementStatus;
import com.circleup.expense_service.exception.SettlementNotFoundException;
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

        Settlement settlement = new Settlement();
        settlement.setSettlementId(UUID.randomUUID().toString());
        settlement.setGroupId(request.getGroupId());
        settlement.setPaidBy(request.getPaidBy());
        settlement.setPaidTo(request.getPaidTo());
        settlement.setAmount(request.getAmount());
        settlement.setStatus(SettlementStatus.PENDING);
        settlement.setCreatedAt(LocalDateTime.now());

        settlementRepository.save(settlement);

        return convertToResponse(settlement);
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
     * Marks a recorded payment as settled. COMPLETED is the only status that can be set; setting
     * it again changes nothing. Existing CANCELLED rows (if any) are still read, but are never
     * completed, and this service never sets CANCELLED.
     */
    @Transactional
    public SettlementResponse updateSettlementStatus(
            String settlementId,
            SettlementStatus status) {

        if (status == null) {
            throw new IllegalArgumentException("Settlement status is required");
        }

        if (status != SettlementStatus.COMPLETED) {
            throw new IllegalArgumentException(
                    "A settlement can only be marked as COMPLETED");
        }

        Settlement settlement = settlementRepository.findById(settlementId)
                .orElseThrow(() ->
                        new SettlementNotFoundException("Settlement not found"));

        // PENDING -> COMPLETED, or COMPLETED again (no change). A cancelled payment stays cancelled.
        if (settlement.getStatus() == SettlementStatus.CANCELLED) {
            throw new IllegalArgumentException(
                    "A cancelled settlement cannot be marked as COMPLETED");
        }

        settlement.setStatus(status);
        settlementRepository.save(settlement);

        return convertToResponse(settlement);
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
