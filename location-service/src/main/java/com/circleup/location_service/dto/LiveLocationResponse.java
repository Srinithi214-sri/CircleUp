package com.circleup.location_service.dto;

import java.time.Instant;
import java.util.UUID;

import com.circleup.location_service.model.LiveLocation;

public record LiveLocationResponse(
        UUID userId,
        UUID groupId,
        double latitude,
        double longitude,
        Instant updatedAt) {

    public static LiveLocationResponse from(LiveLocation location) {
        return new LiveLocationResponse(
                location.getUserId(),
                location.getGroupId(),
                location.getLatitude(),
                location.getLongitude(),
                location.getUpdatedAt());
    }
}
