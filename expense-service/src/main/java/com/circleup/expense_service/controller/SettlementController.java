package com.circleup.expense_service.controller;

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

import com.circleup.expense_service.dto.SettlementRequest;
import com.circleup.expense_service.dto.SettlementResponse;
import com.circleup.expense_service.enums.SettlementStatus;
import com.circleup.expense_service.service.SettlementService;

import jakarta.validation.Valid;

@RestController
@RequestMapping("/api/settlements")
public class SettlementController {
    private final SettlementService settlementService;

    public SettlementController(SettlementService settlementService) {
        this.settlementService = settlementService;
    }

    // Create settlement
    @PostMapping
    public ResponseEntity<SettlementResponse> createSettlement(
            @Valid @RequestBody SettlementRequest request) {

        SettlementResponse response =
                settlementService.createSettlement(request);

        return new ResponseEntity<>(response, HttpStatus.CREATED);
    }

    // Get settlement by ID
    @GetMapping("/{settlementId}")
    public ResponseEntity<SettlementResponse> getSettlementById(
            @PathVariable String settlementId) {

        return ResponseEntity.ok(
                settlementService.getSettlementById(settlementId));
    }

    // Get all settlements
    @GetMapping
    public ResponseEntity<List<SettlementResponse>> getAllSettlements() {

        return ResponseEntity.ok(
                settlementService.getAllSettlements());
    }

    // Update settlement status
    @PatchMapping("/{settlementId}/status")
    public ResponseEntity<SettlementResponse> updateSettlementStatus(
            @PathVariable String settlementId,
            @RequestParam SettlementStatus status) {

        return ResponseEntity.ok(
                settlementService.updateSettlementStatus(
                        settlementId, status));
    }

    // Delete settlement
    @DeleteMapping("/{settlementId}")
    public ResponseEntity<Void> deleteSettlement(
            @PathVariable String settlementId) {

        settlementService.deleteSettlement(settlementId);

        return ResponseEntity.noContent().build();
    }

}
