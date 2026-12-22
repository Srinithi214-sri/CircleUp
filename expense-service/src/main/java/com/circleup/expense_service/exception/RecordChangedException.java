package com.circleup.expense_service.exception;

/**
 * Between the permission check and the write, the record's group or owner changed, so the
 * permission check no longer applies. Nothing is written; answered with 409 so the client can
 * retry.
 */
public class RecordChangedException extends RuntimeException {

    public RecordChangedException() {
        super("The record changed while this request was being processed; please retry");
    }
}
