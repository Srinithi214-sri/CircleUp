package com.circleup.media_service.exception;

// The user has no UPI QR. Maps to 404.
public class UpiQrNotFoundException extends RuntimeException {

    public UpiQrNotFoundException() {
        super("No UPI QR has been uploaded");
    }
}
