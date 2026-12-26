package com.circleup.location_service.dto;

import java.time.Instant;
import java.util.UUID;

import com.circleup.location_service.model.LiveLocation;

// expiresAt: when the user's sharing session ends, so a client can remove the marker then
public record LiveLocationResponse(
        UUID userId,
        UUID groupId,
        double latitude,
        double longitude,
        Instant updatedAt,
        Instant expiresAt) {

    public static LiveLocationResponse from(LiveLocation location, Instant expiresAt) {
        return new LiveLocationResponse(
                location.getUserId(),
                location.getGroupId(),
                location.getLatitude(),
                location.getLongitude(),
                location.getUpdatedAt(),
                expiresAt);
    }
}
