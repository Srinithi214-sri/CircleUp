package com.circleup.location_service.model;

import java.time.Instant;
import java.util.UUID;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

// The latest position of a user who is sharing their location with a group.
// Kept in Valkey only while the sharing session lasts (see LocationRedisKeys).
@Data
@NoArgsConstructor
@AllArgsConstructor
public class LiveLocation {

    private UUID userId;
    private UUID groupId;
    private double latitude;
    private double longitude;
    private Instant updatedAt;
}
