package com.circleup.location_service.service;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;

import org.springframework.stereotype.Service;

import com.circleup.location_service.config.LocationRedisKeys;
import com.circleup.location_service.dto.LocationPinResponse;
import com.circleup.location_service.exception.InvalidLocationRequestException;
import com.circleup.location_service.model.OneTimeLocationPin;
import com.circleup.location_service.repository.LocationPinRepository;

/**
 * One-time location pins: a single fixed position shared with a group for 24 hours. Pins are
 * never updated; they have nothing to do with live sharing. {@code userId} is always the
 * authenticated caller, passed in by the controller. Group membership checks come in Phase 5.
 */
@Service
public class LocationPinService {

    private final LocationPinRepository repository;

    public LocationPinService(LocationPinRepository repository) {
        this.repository = repository;
    }

    /**
     * @throws InvalidLocationRequestException coordinates out of range
     */
    public LocationPinResponse createPin(UUID userId, UUID groupId, double latitude, double longitude) {
        LiveLocationService.validateCoordinates(latitude, longitude);

        // Millisecond precision, the same as the Valkey expiry, so the stored expiresAt and the TTL match
        Instant createdAt = Instant.now().truncatedTo(ChronoUnit.MILLIS);
        OneTimeLocationPin pin = new OneTimeLocationPin(
                UUID.randomUUID(), userId, groupId, latitude, longitude,
                createdAt, createdAt.plus(LocationRedisKeys.PIN_TTL));

        repository.save(pin);
        return LocationPinResponse.from(pin);
    }

    /**
     * Deletes the pins a removed member shared with the group up to {@code removedAt}. Pins created
     * later (the user rejoined) and pins in other groups are kept.
     *
     * @return how many pins were deleted
     */
    public int removePinsOfRemovedMember(UUID groupId, UUID userId, Instant removedAt) {
        return repository.deleteUserPins(groupId, userId, removedAt);
    }

    /** The group's pins that have not expired, newest first. Never includes another group's pins. */
    public List<LocationPinResponse> getActivePins(UUID groupId) {
        Instant now = Instant.now();
        return repository.findActivePins(groupId, now).stream()
                .filter(pin -> groupId.equals(pin.getGroupId()) && pin.getExpiresAt().isAfter(now))
                .map(LocationPinResponse::from)
                .toList();
    }
}
