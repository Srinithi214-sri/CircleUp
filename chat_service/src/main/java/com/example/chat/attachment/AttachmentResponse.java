package com.example.chat.attachment;

import java.util.UUID;

public record AttachmentResponse(
        UUID mediaId,
        String contentType,
        long sizeBytes,
        String originalFilename,
        boolean hasThumbnail) {
}
