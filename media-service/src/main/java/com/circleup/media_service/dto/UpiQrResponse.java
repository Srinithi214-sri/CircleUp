package com.circleup.media_service.dto;

import java.time.Instant;
import java.util.UUID;

import com.circleup.media_service.model.UpiQrCode;

/**
 * Metadata of a user's UPI QR image. The SeaweedFS object key is internal and never returned.
 *
 * @param ownerId   the user the QR belongs to
 * @param updatedAt when it was last uploaded or replaced
 */
public record UpiQrResponse(
        UUID ownerId,
        String contentType,
        long fileSize,
        Instant createdAt,
        Instant updatedAt) {

    public static UpiQrResponse from(UpiQrCode qr) {
        return new UpiQrResponse(
                qr.getOwnerId(),
                qr.getContentType(),
                qr.getFileSize(),
                qr.getCreatedAt(),
                qr.getUpdatedAt());
    }
}
