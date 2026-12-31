package com.circleup.location_service.dto;

import java.time.Instant;
import java.util.UUID;

import com.circleup.location_service.model.LocationSharingSession;

public record LocationSharingResponse(
        UUID sessionId,
        UUID userId,
        UUID groupId,
        Instant startedAt,
        Instant expiresAt,
        boolean active) {

    public static LocationSharingResponse from(LocationSharingSession session) {
        return new LocationSharingResponse(
                session.getSessionId(),
                session.getUserId(),
                session.getGroupId(),
                session.getStartedAt(),
                session.getExpiresAt(),
                session.isActive());
    }
}
