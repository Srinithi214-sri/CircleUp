package com.circleup.location_service.model;

import java.time.Instant;
import java.util.UUID;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

// A user sharing their live location with one group until expiresAt (or until they stop).
@Data
@NoArgsConstructor
@AllArgsConstructor
public class LocationSharingSession {

    private UUID sessionId;
    private UUID userId;
    private UUID groupId;
    private Instant startedAt;
    private Instant expiresAt;
    private boolean active;
}
