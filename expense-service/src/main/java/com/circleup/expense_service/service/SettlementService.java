
package com.circleup.expense_service.service;

import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import com.circleup.expense_service.dto.SettlementRequest;
import com.circleup.expense_service.dto.SettlementResponse;
import com.circleup.expense_service.enums.SettlementStatus;
import com.circleup.expense_service.exception.SettlementNotFoundException;
import com.circleup.expense_service.model.Settlement;
import com.circleup.expense_service.repository.SettlementRepository;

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

    // One group's settlements, newest first.
    // (Listing every group's settlements would show them to people outside the group.)
    @Transactional(readOnly = true)
    public List<SettlementResponse> getGroupSettlements(String groupId) {

        return settlementRepository.findByGroupIdOrderByCreatedAtDesc(groupId)
                .stream()
                .map(this::convertToResponse)
                .toList();
    }

    // The group was deleted in group-service, so its settlements point at nothing any more.
    // Returns how many settlements were deleted.
    @Transactional
    public int deleteForGroup(String groupId) {

        return settlementRepository.deleteByGroupId(groupId);
    }

    @Transactional
    public SettlementResponse updateSettlementStatus(
            String settlementId,
            SettlementStatus status) {

        if (status == null) {
            throw new IllegalArgumentException("Settlement status is required");
        }

        Settlement settlement = settlementRepository.findById(settlementId)
                .orElseThrow(() ->
                        new SettlementNotFoundException("Settlement not found"));

        if (settlement.getStatus() == SettlementStatus.COMPLETED
                && status != SettlementStatus.COMPLETED) {
            throw new IllegalArgumentException(
                    "Completed settlement cannot be reverted");
        }

        settlement.setStatus(status);

        settlementRepository.save(settlement);

        return convertToResponse(settlement);
    }

    @Transactional
    public void deleteSettlement(String settlementId) {

        Settlement settlement = settlementRepository.findById(settlementId)
                .orElseThrow(() ->
                        new SettlementNotFoundException("Settlement not found"));

        settlementRepository.delete(settlement);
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
