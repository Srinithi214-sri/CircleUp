package com.example.chat.attachment;

import java.util.UUID;

public interface MediaMetadataClient {
    record MediaMetadata(
            UUID id,
            String fileName,
            String contentType,
            long fileSize,
            UUID uploadedBy,
            UUID groupId,
            boolean hasThumbnail) {
    }

    MediaMetadata fetchMetadata(UUID mediaId, String bearerToken);
}
