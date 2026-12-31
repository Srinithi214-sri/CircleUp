package com.circleup.media_service.exception;

// The QR was uploaded, replaced or deleted by another request at the same moment. Maps to 409.
public class UpiQrConflictException extends RuntimeException {

    public UpiQrConflictException() {
        super("Your UPI QR was changed by another request at the same time. Please try again.");
    }
}
