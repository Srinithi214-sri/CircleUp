package com.circleup.expense_service.exception;

/**
 * The payment is not in a state that allows this, e.g. confirming a payment nobody has marked as
 * paid, or reusing the Idempotency-Key of a cancelled attempt. Nothing is written; answered with 409.
 */
public class SettlementStateConflictException extends RuntimeException {

    public SettlementStateConflictException(String message) {
        super(message);
    }
}
