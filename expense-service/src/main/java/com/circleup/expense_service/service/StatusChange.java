package com.circleup.expense_service.service;

import com.circleup.expense_service.dto.SettlementResponse;

/**
 * A settlement after a status change. completedNow is true only for the request that moved it
 * from PENDING to COMPLETED, so "marked as paid" is announced once, however often it is sent.
 */
public record StatusChange(SettlementResponse settlement, boolean completedNow) {
}
