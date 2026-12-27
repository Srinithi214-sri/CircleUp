package com.circleup.location_service.dto;

import java.time.Instant;
import java.util.UUID;

import com.circleup.location_service.model.OneTimeLocationPin;

public record LocationPinResponse(
        UUID pinId,
        UUID userId,
        UUID groupId,
        double latitude,
        double longitude,
        Instant createdAt,
        Instant expiresAt) {

    public static LocationPinResponse from(OneTimeLocationPin pin) {
        return new LocationPinResponse(
                pin.getPinId(),
                pin.getUserId(),
                pin.getGroupId(),
                pin.getLatitude(),
                pin.getLongitude(),
                pin.getCreatedAt(),
                pin.getExpiresAt());
    }
}
