package com.circleup.expense_service.service;

import com.circleup.expense_service.dto.SettlementResponse;

/**
 * The answer to "record this payment" when the request carried an Idempotency-Key.
 *
 * @param settlement the payment
 * @param replayed   true when this key had already recorded the payment, so nothing new was saved
 */
public record RecordedSettlement(SettlementResponse settlement, boolean replayed) {
}
