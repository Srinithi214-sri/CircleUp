package com.circleup.media_service.exception;

// SeaweedFS could not store the image. Maps to 502.
public class StorageException extends RuntimeException {

    public StorageException(String message, Throwable cause) {
        super(message, cause);
    }
}
