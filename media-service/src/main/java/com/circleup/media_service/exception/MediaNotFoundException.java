package com.circleup.media_service.exception;

import java.util.UUID;

// No image with this ID, or the image has no thumbnail. Maps to 404.
public class MediaNotFoundException extends RuntimeException {

    public MediaNotFoundException(UUID mediaId) {
        super("Media not found: " + mediaId);
    }

    public MediaNotFoundException(String message) {
        super(message);
    }
}
