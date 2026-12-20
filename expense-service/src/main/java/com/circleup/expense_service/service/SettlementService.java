package com.circleup.expense_service.service;

import java.time.LocalDateTime;
import java.util.List;

import org.springframework.stereotype.Service;

import com.circleup.expense_service.dto.SettlementRequest;
import com.circleup.expense_service.dto.SettlementResponse;
import com.circleup.expense_service.enums.SettlementStatus;
import com.circleup.expense_service.model.Settlement;
import com.circleup.expense_service.repository.SettlementRepository;
import java.util.UUID;
import com.circleup.expense_service.exception.SettlementNotFoundException;
@Service
public class SettlementService {
      private final SettlementRepository settlementRepository;

    public SettlementService(SettlementRepository settlementRepository) {
        this.settlementRepository = settlementRepository;
    }

    // Create a settlement
    public SettlementResponse createSettlement(SettlementRequest request) {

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

    // Get settlement by ID
    public SettlementResponse getSettlementById(String settlementId) {

        Settlement settlement = settlementRepository.findById(settlementId)
                .orElseThrow(() ->
                        new SettlementNotFoundException("Settlement not found"));

        return convertToResponse(settlement);
    }

    // Get all settlements
    public List<SettlementResponse> getAllSettlements() {

        return settlementRepository.findAll()
                .stream()
                .map(this::convertToResponse)
                .toList();
    }

    // Update settlement status
    public SettlementResponse updateSettlementStatus(
            String settlementId,
            SettlementStatus status) {

        Settlement settlement = settlementRepository.findById(settlementId)
                .orElseThrow(() ->
                        new SettlementNotFoundException("Settlement not found"));

        settlement.setStatus(status);

        settlementRepository.save(settlement);

        return convertToResponse(settlement);
    }

    // Delete settlement
    public void deleteSettlement(String settlementId) {

        if (settlementRepository.findById(settlementId).isEmpty()) {
            throw new SettlementNotFoundException("Settlement not found");
        }

        settlementRepository.deleteById(settlementId);
    }

    // Convert model into response DTO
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
