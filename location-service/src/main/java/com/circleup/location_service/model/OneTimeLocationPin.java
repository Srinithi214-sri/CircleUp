package com.circleup.location_service.model;

import java.time.Instant;
import java.util.UUID;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

// A single position shared once with a group ("I am here"); it expires 24 hours after createdAt.
@Data
@NoArgsConstructor
@AllArgsConstructor
public class OneTimeLocationPin {

    private UUID pinId;
    private UUID userId;
    private UUID groupId;
    private double latitude;
    private double longitude;
    private Instant createdAt;
    private Instant expiresAt;
}
