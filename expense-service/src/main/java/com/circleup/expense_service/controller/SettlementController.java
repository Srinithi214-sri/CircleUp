
package com.circleup.expense_service.controller;

import java.util.Arrays;
import java.util.List;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.circleup.expense_service.client.GroupAccess;
import com.circleup.expense_service.dto.SettlementRequest;
import com.circleup.expense_service.dto.SettlementResponse;
import com.circleup.expense_service.enums.SettlementStatus;
import com.circleup.expense_service.service.SettlementService;

import jakarta.validation.Valid;

// Only members of a group can see or change its settlements, like ExpenseController
@RestController
@RequestMapping("/api/settlements")
public class SettlementController {
    private final SettlementService settlementService;
    private final GroupAccess groupAccess;

    public SettlementController(SettlementService settlementService, GroupAccess groupAccess) {
        this.settlementService = settlementService;
        this.groupAccess = groupAccess;
    }

    // Create settlement
    @PostMapping
    public ResponseEntity<SettlementResponse> createSettlement(
            @Valid @RequestBody SettlementRequest request) {

        // The current user, the payer and the receiver must all be in the group
        groupAccess.requireMembers(request.getGroupId(),
                Arrays.asList(request.getPaidBy(), request.getPaidTo()));

        SettlementResponse response =
                settlementService.createSettlement(request);

        return new ResponseEntity<>(response, HttpStatus.CREATED);
    }

    // Get settlement by ID
    @GetMapping("/{settlementId}")
    public ResponseEntity<SettlementResponse> getSettlementById(
            @PathVariable String settlementId) {

        SettlementResponse settlement = settlementService.getSettlementById(settlementId);
        groupAccess.requireMember(settlement.getGroupId());

        return ResponseEntity.ok(settlement);
    }

    // Get one group's settlements: GET /api/settlements?groupId=...
    @GetMapping
    public ResponseEntity<List<SettlementResponse>> getGroupSettlements(
            @RequestParam String groupId) {

        groupAccess.requireMember(groupId);

        return ResponseEntity.ok(
                settlementService.getGroupSettlements(groupId));
    }

    // Update settlement status
    @PatchMapping("/{settlementId}/status")
    public ResponseEntity<SettlementResponse> updateSettlementStatus(
            @PathVariable String settlementId,
            @RequestParam SettlementStatus status) {

        groupAccess.requireMember(settlementService.getSettlementById(settlementId).getGroupId());

        return ResponseEntity.ok(
                settlementService.updateSettlementStatus(
                        settlementId, status));
    }

    // Delete settlement
    @DeleteMapping("/{settlementId}")
    public ResponseEntity<Void> deleteSettlement(
            @PathVariable String settlementId) {

        groupAccess.requireMember(settlementService.getSettlementById(settlementId).getGroupId());
        settlementService.deleteSettlement(settlementId);

        return ResponseEntity.noContent().build();
    }

}
