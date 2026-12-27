package com.circleup.location_service.service;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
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

    /** Reads of the session per update or stop, when it changed between the read and the save. */
    private static final int SAVE_ATTEMPTS = 2;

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

        // The save only happens while the session just read still exists. If a stop (or a stop and a
        // new start) got in between, the session is read again: that gives the usual 404/409/410, or
        // the position goes to the new session.
        for (int attempt = 1; ; attempt++) {
            LocationSharingSession session = requireActiveSession(userId, groupId);
            LiveLocation location = new LiveLocation(userId, groupId, latitude, longitude, Instant.now());
            if (repository.saveLiveLocation(session, location)) {
                return LiveLocationResponse.from(location, session.getExpiresAt());
            }
            if (attempt == SAVE_ATTEMPTS) {
                throw new SessionNotFoundException(groupId);
            }
        }
    }

    /**
     * Ends the user's sharing with the group: the session, latest position and index entry go.
     *
     * @throws SessionNotFoundException       no session (never started, or already expired)
     * @throws SessionAlreadyStoppedException already stopped
     * @throws SessionExpiredException        the session's time is up
     */
    public void stopSharing(UUID userId, UUID groupId) {
        // As in updateLocation: if the session changed in between, read it again
        for (int attempt = 1; ; attempt++) {
            LocationSharingSession session = requireActiveSession(userId, groupId);
            if (repository.removeSharing(session)) {
                return;
            }
            if (attempt == SAVE_ATTEMPTS) {
                throw new SessionNotFoundException(groupId);
            }
        }
    }

    /**
     * Ends the sharing of a user who was removed from the group at {@code removedAt}, the same way as
     * a manual stop (so LOCATION_SHARING_STOPPED is published). A session started after the removal
     * (the user rejoined) is left alone, so a repeated or replayed event does no harm.
     *
     * @return whether a session was ended
     */
    public boolean endSharingOfRemovedMember(UUID groupId, UUID userId, Instant removedAt) {
        for (int attempt = 1; ; attempt++) {
            LocationSharingSession session = repository.findSession(groupId, userId).orElse(null);
            if (session == null || !session.isActive() || session.getStartedAt().isAfter(removedAt)) {
                return false;
            }
            if (repository.removeSharing(session)) {
                return true;
            }
            if (attempt == SAVE_ATTEMPTS) {
                return false;
            }
        }
    }

    /**
     * Latest positions of everyone currently sharing with the group, each with when its session
     * ends. Stopped and expired sessions, users who have not sent a position yet, and anything from
     * another group are left out.
     */
    public List<LiveLocationResponse> getActiveGroupLocations(UUID groupId) {
        Map<UUID, Instant> expiries = repository.findActiveSessionExpiries(groupId, Instant.now());

        return repository.findLiveLocations(groupId, expiries.keySet()).stream()
                .filter(location -> groupId.equals(location.getGroupId()))
                .filter(location -> expiries.containsKey(location.getUserId()))
                .map(location -> LiveLocationResponse.from(location, expiries.get(location.getUserId())))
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
