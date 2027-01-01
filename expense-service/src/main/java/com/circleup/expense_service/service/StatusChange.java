package com.circleup.expense_service.service;

import com.circleup.expense_service.dto.SettlementResponse;

/**
 * A settlement after a status change request. changed is true only for the request that actually
 * moved it (e.g. PENDING to CLAIMED); a repeated request finds it already there and gets false, so
 * each change is announced once, however often it is sent.
 */
public record StatusChange(SettlementResponse settlement, boolean changed) {
}
