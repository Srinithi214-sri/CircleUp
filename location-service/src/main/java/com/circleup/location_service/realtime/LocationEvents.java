package com.circleup.location_service.realtime;

import java.time.Instant;
import java.util.UUID;

import com.circleup.location_service.model.LiveLocation;
import com.circleup.location_service.model.LocationSharingSession;

/**
 * Live-sharing events for the group's WebSocket subscribers. LiveLocationRepository adds them to
 * notification-service's stream (circleup:realtime-events) in the same Lua script as the change
 * itself, using notification-service's publishing contract:
 *
 * <pre>
 * type    = one of the constants below
 * target  = group:{groupId}
 * payload = one of the records below, as a JSON string
 * </pre>
 *
 * Browsers subscribed to /topic/groups/{groupId} receive {"type": ..., "payload": {...}}. Every
 * payload has the sessionId, so a client can ignore late events for a session it saw stop.
 */
public final class LocationEvents {

    public static final String SHARING_STARTED = "LOCATION_SHARING_STARTED";
    public static final String LOCATION_UPDATED = "LIVE_LOCATION_UPDATED";
    public static final String SHARING_STOPPED = "LOCATION_SHARING_STOPPED";

    private LocationEvents() {
    }

    public static String target(UUID groupId) {
        return "group:" + groupId;
    }

    public record SharingStarted(UUID sessionId, UUID groupId, UUID userId, Instant startedAt, Instant expiresAt) {

        public static SharingStarted of(LocationSharingSession session) {
            return new SharingStarted(session.getSessionId(), session.getGroupId(), session.getUserId(),
                    session.getStartedAt(), session.getExpiresAt());
        }
    }

    public record LocationUpdated(UUID sessionId, UUID groupId, UUID userId, double latitude, double longitude,
                                  Instant updatedAt, Instant expiresAt) {

        public static LocationUpdated of(LocationSharingSession session, LiveLocation location) {
            return new LocationUpdated(session.getSessionId(), location.getGroupId(), location.getUserId(),
                    location.getLatitude(), location.getLongitude(), location.getUpdatedAt(), session.getExpiresAt());
        }
    }

    // reason is always STOPPED for now (expiry is not announced: clients use expiresAt)
    public record SharingStopped(UUID sessionId, UUID groupId, UUID userId, String reason) {

        public static SharingStopped of(LocationSharingSession session) {
            return new SharingStopped(session.getSessionId(), session.getGroupId(), session.getUserId(), "STOPPED");
        }
    }
}
