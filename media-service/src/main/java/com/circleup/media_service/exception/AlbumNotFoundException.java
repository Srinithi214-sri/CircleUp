package com.circleup.media_service.exception;

import java.util.UUID;

// No album with this ID. Maps to 404.
public class AlbumNotFoundException extends RuntimeException {

    public AlbumNotFoundException(UUID albumId) {
        super("Album not found: " + albumId);
    }
}
