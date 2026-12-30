package com.circleup.media_service.dto;

import java.time.Instant;
import java.util.UUID;

import com.circleup.media_service.model.Media;

/**
 * Metadata of an uploaded image. The SeaweedFS object keys are internal and never returned.
 *
 * @param groupId      null for a personal upload
 * @param albumId      the album the image is in; null if none
 * @param hasThumbnail whether a thumbnail was stored for this image
 * @param favorite     whether the current user has favorited this image
 */
public record MediaResponse(
        UUID id,
        String fileName,
        String contentType,
        long fileSize,
        UUID uploadedBy,
        UUID groupId,
        UUID albumId,
        boolean hasThumbnail,
        Instant createdAt,
        boolean favorite) {

    /** Not favorited, as for a new upload. */
    public static MediaResponse from(Media media) {
        return from(media, false);
    }

    public static MediaResponse from(Media media, boolean favorite) {
        return new MediaResponse(
                media.getId(),
                media.getFileName(),
                media.getContentType(),
                media.getFileSize(),
                media.getUploadedBy(),
                media.getGroupId(),
                media.getAlbumId(),
                media.getThumbnailKey() != null,
                media.getCreatedAt(),
                favorite);
    }
}
