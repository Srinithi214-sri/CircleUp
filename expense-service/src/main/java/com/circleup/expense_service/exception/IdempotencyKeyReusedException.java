package com.circleup.expense_service.exception;

/**
 * An Idempotency-Key that already recorded a payment came back with a different payment
 * (another payer, receiver or amount). Most likely a client bug: a new payment needs a new key.
 * Nothing is written; answered with 422.
 */
public class IdempotencyKeyReusedException extends RuntimeException {
    public IdempotencyKeyReusedException() {
        super("This Idempotency-Key was already used for a different payment. Use a new key for a new payment.");
    }
}
