package com.circleup.media_service.dto;

import java.time.Instant;
import java.util.UUID;

import com.circleup.media_service.model.Media;

/**
 * Metadata of an uploaded image. The SeaweedFS object key is internal and never returned.
 *
 * @param groupId null for a personal upload
 */
public record MediaResponse(
        UUID id,
        String fileName,
        String contentType,
        long fileSize,
        UUID uploadedBy,
        UUID groupId,
        Instant createdAt) {

    public static MediaResponse from(Media media) {
        return new MediaResponse(
                media.getId(),
                media.getFileName(),
                media.getContentType(),
                media.getFileSize(),
                media.getUploadedBy(),
                media.getGroupId(),
                media.getCreatedAt());
    }
}
