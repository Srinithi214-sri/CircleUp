package com.circleup.expense_service.controller;

import org.springframework.data.domain.Page;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.circleup.expense_service.dto.SettlementRequest;
import com.circleup.expense_service.dto.SettlementResponse;
import com.circleup.expense_service.enums.SettlementStatus;
import com.circleup.expense_service.security.AuthenticatedUser;
import com.circleup.expense_service.service.RecordedSettlement;
import com.circleup.expense_service.service.SettlementAccessService;

import jakarta.validation.Valid;

// Recording, reading and completing payments are checked against group-service; see
// SettlementAccessService.
@RestController
@RequestMapping("/api/settlements")
public class SettlementController {

    static final String IDEMPOTENCY_KEY = "Idempotency-Key";
    static final String IDEMPOTENT_REPLAYED = "Idempotent-Replayed";

    private final SettlementAccessService settlementAccessService;

    public SettlementController(SettlementAccessService settlementAccessService) {
        this.settlementAccessService = settlementAccessService;
    }

    // Record a payment. With an Idempotency-Key header (any random text, e.g. a UUID), sending the
    // same request again returns the payment the first one recorded instead of recording it twice:
    // still 201, plus "Idempotent-Replayed: true". Without the header, every request records a payment.
    @PostMapping
    public ResponseEntity<SettlementResponse> createSettlement(
            @Valid @RequestBody SettlementRequest request,
            @RequestHeader(name = IDEMPOTENCY_KEY, required = false) String idempotencyKey) {

        if (idempotencyKey == null) {
            SettlementResponse response =
                    settlementAccessService.createSettlement(request, AuthenticatedUser.current());
            return new ResponseEntity<>(response, HttpStatus.CREATED);
        }

        RecordedSettlement recorded =
                settlementAccessService.recordSettlement(request, idempotencyKey, AuthenticatedUser.current());
        ResponseEntity.BodyBuilder response = ResponseEntity.status(HttpStatus.CREATED);
        if (recorded.replayed()) {
            response.header(IDEMPOTENT_REPLAYED, "true");
        }
        return response.body(recorded.settlement());
    }

    // Get settlement by ID
    @GetMapping("/{settlementId}")
    public ResponseEntity<SettlementResponse> getSettlementById(
            @PathVariable String settlementId) {

        return ResponseEntity.ok(
                settlementAccessService.getSettlementById(settlementId, AuthenticatedUser.current()));
    }

    // A group's settlement history, newest first, with pagination
    @GetMapping("/group/{groupId}")
    public ResponseEntity<Page<SettlementResponse>> getGroupSettlements(
            @PathVariable String groupId,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "10") int size) {

        if (!HistoryPages.isValid(page, size)) {
            return ResponseEntity.badRequest().build();
        }

        return ResponseEntity.ok(settlementAccessService.getGroupSettlements(
                groupId, HistoryPages.newestFirst(page, size, "settlementId"), AuthenticatedUser.current()));
    }

    // Mark a payment as settled: status=COMPLETED is the only accepted value
    @PatchMapping("/{settlementId}/status")
    public ResponseEntity<SettlementResponse> updateSettlementStatus(
            @PathVariable String settlementId,
            @RequestParam SettlementStatus status) {

        return ResponseEntity.ok(
                settlementAccessService.updateSettlementStatus(settlementId, status, AuthenticatedUser.current()));
    }
}
