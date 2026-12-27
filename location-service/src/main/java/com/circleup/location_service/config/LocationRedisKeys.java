package com.circleup.location_service.config;

import java.time.Duration;
import java.util.UUID;

/**
 * Valkey key names for Location Service. Every key starts with "location:" so it never clashes
 * with the other services sharing the same Valkey instance.
 *
 * <pre>
 * location:session:{groupId}:{userId}  the user's sharing session in a group (at most one)
 * location:live:{groupId}:{userId}     the user's latest position in that group
 * location:stopped:{groupId}:{userId}  marker: the user stopped that session before it expired
 * location:group:{groupId}:sharing     sorted set of the group's sharing users, scored by expiry (epoch ms)
 * location:pin:{pinId}                 a one-time location pin
 * location:group:{groupId}:pins        sorted set of the group's pin IDs, scored by expiry (epoch ms)
 * location:publish-throttle:{sessionId} marker, a few seconds: an update event was just published
 * </pre>
 *
 * The session, live and stopped keys expire when the sharing duration ends; the group index
 * expires with its last member, and expired members are dropped from it when it is read.
 * A pin expires after {@link #PIN_TTL}, and the group's pin index works like the sharing index.
 * Valkey removes expired keys itself.
 */
public final class LocationRedisKeys {

    public static final String PREFIX = "location:";

    /** One-time pins are kept for 24 hours. */
    public static final Duration PIN_TTL = Duration.ofHours(24);

    private LocationRedisKeys() {
    }

    public static String session(UUID groupId, UUID userId) {
        return PREFIX + "session:" + groupId + ":" + userId;
    }

    public static String liveLocation(UUID groupId, UUID userId) {
        return PREFIX + "live:" + groupId + ":" + userId;
    }

    public static String stopped(UUID groupId, UUID userId) {
        return PREFIX + "stopped:" + groupId + ":" + userId;
    }

    public static String groupSharing(UUID groupId) {
        return PREFIX + "group:" + groupId + ":sharing";
    }

    public static String pin(UUID pinId) {
        return PREFIX + "pin:" + pinId;
    }

    public static String groupPins(UUID groupId) {
        return PREFIX + "group:" + groupId + ":pins";
    }

    /** Marker: a LIVE_LOCATION_UPDATED event was published for this session in the last few seconds. */
    public static String publishThrottle(UUID sessionId) {
        return PREFIX + "publish-throttle:" + sessionId;
    }
}
