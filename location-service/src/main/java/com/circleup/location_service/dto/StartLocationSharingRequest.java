package com.circleup.location_service.dto;

import java.util.UUID;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;

/**
 * Start sharing live location with a group. The user is the authenticated caller.
 *
 * @param durationMinutes how long to share; the session and its live data expire after this
 */
public record StartLocationSharingRequest(
        @NotNull UUID groupId,
        @NotNull @Min(1) @Max(1440) Integer durationMinutes) {
}
