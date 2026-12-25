package com.circleup.media_service.exception;

// The caller may see the resource but not do this (for example, delete someone else's album). Maps to 403.
public class OperationNotPermittedException extends RuntimeException {

    public OperationNotPermittedException(String message) {
        super(message);
    }
}
