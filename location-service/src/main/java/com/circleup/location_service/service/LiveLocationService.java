package com.circleup.location_service.service;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import org.springframework.stereotype.Service;

import com.circleup.location_service.dto.LiveLocationResponse;
import com.circleup.location_service.dto.LocationSharingResponse;
import com.circleup.location_service.exception.ActiveSessionExistsException;
import com.circleup.location_service.exception.InvalidLocationRequestException;
import com.circleup.location_service.exception.SessionAlreadyStoppedException;
import com.circleup.location_service.exception.SessionExpiredException;
import com.circleup.location_service.exception.SessionNotFoundException;
import com.circleup.location_service.model.LiveLocation;
import com.circleup.location_service.model.LocationSharingSession;
import com.circleup.location_service.repository.LiveLocationRepository;

/**
 * Live location sharing with a group. {@code userId} is always the authenticated caller, passed
 * in by the controller; it never comes from a request body. Group membership checks come in Phase 5.
 */
@Service
public class LiveLocationService {

    /** The app offers 15, 60, 480 and 1440 minutes; any custom value in this range is allowed too. */
    static final int MIN_DURATION_MINUTES = 1;
    static final int MAX_DURATION_MINUTES = 1440;

    private final LiveLocationRepository repository;

    public LiveLocationService(LiveLocationRepository repository) {
        this.repository = repository;
    }

    /**
     * @throws InvalidLocationRequestException duration outside 1-1440 minutes
     * @throws ActiveSessionExistsException    the user is already sharing with this group
     */
    public LocationSharingResponse startSharing(UUID userId, UUID groupId, int durationMinutes) {
        if (durationMinutes < MIN_DURATION_MINUTES || durationMinutes > MAX_DURATION_MINUTES) {
            throw new InvalidLocationRequestException("durationMinutes must be between 1 and 1440");
        }
        Duration duration = Duration.ofMinutes(durationMinutes);
        Instant now = Instant.now();

        LocationSharingSession session =
                new LocationSharingSession(UUID.randomUUID(), userId, groupId, now, now.plus(duration), true);

        if (!repository.saveNewSession(session, duration)) {
            throw new ActiveSessionExistsException(groupId);
        }
        return LocationSharingResponse.from(session);
    }

    /**
     * Replaces the user's latest position. The session keeps its original expiry: the position is
     * stored only for the time the session has left.
     *
     * @throws InvalidLocationRequestException coordinates out of range
     * @throws SessionNotFoundException        no session (never started, or already expired)
     * @throws SessionAlreadyStoppedException  the user stopped sharing
     * @throws SessionExpiredException         the session's time is up
     */
    public LiveLocationResponse updateLocation(UUID userId, UUID groupId, double latitude, double longitude) {
        validateCoordinates(latitude, longitude);
        LocationSharingSession session = requireActiveSession(userId, groupId);

        Instant now = Instant.now();
        Duration remaining = Duration.between(now, session.getExpiresAt());
        if (!remaining.isPositive()) {
            throw new SessionExpiredException(groupId);
        }

        LiveLocation location = new LiveLocation(userId, groupId, latitude, longitude, now);
        repository.saveLiveLocation(location, remaining);
        return LiveLocationResponse.from(location);
    }

    /**
     * Ends the user's sharing with the group: the session, latest position and index entry go.
     *
     * @throws SessionNotFoundException       no session (never started, or already expired)
     * @throws SessionAlreadyStoppedException already stopped
     * @throws SessionExpiredException        the session's time is up
     */
    public void stopSharing(UUID userId, UUID groupId) {
        LocationSharingSession session = requireActiveSession(userId, groupId);
        repository.removeSharing(groupId, userId, Duration.between(Instant.now(), session.getExpiresAt()));
    }

    /**
     * Latest positions of everyone currently sharing with the group. Stopped and expired sessions,
     * users who have not sent a position yet, and anything from another group are left out.
     */
    public List<LiveLocationResponse> getActiveGroupLocations(UUID groupId) {
        List<UUID> sharingUserIds = repository.findActiveMemberIds(groupId, Instant.now());

        return repository.findLiveLocations(groupId, sharingUserIds).stream()
                .filter(location -> groupId.equals(location.getGroupId()))
                .map(LiveLocationResponse::from)
                .toList();
    }

    private LocationSharingSession requireActiveSession(UUID userId, UUID groupId) {
        LocationSharingSession session = repository.findSession(groupId, userId).orElse(null);
        if (session == null) {
            if (repository.isStopped(groupId, userId)) {
                throw new SessionAlreadyStoppedException(groupId);
            }
            throw new SessionNotFoundException(groupId);
        }
        if (!session.isActive()) {
            throw new SessionAlreadyStoppedException(groupId);
        }
        if (!session.getExpiresAt().isAfter(Instant.now())) {
            throw new SessionExpiredException(groupId);
        }
        return session;
    }

    // Also used by LocationPinService
    static void validateCoordinates(double latitude, double longitude) {
        if (!(latitude >= -90 && latitude <= 90)) {
            throw new InvalidLocationRequestException("latitude must be between -90 and 90");
        }
        if (!(longitude >= -180 && longitude <= 180)) {
            throw new InvalidLocationRequestException("longitude must be between -180 and 180");
        }
    }
}
