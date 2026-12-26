package com.circleup.location_service.repository;

import java.time.Duration;
import java.time.Instant;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ZSetOperations.TypedTuple;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.stereotype.Repository;

import com.circleup.location_service.config.LocationRedisKeys;
import com.circleup.location_service.model.LiveLocation;
import com.circleup.location_service.model.LocationSharingSession;
import com.circleup.location_service.realtime.LocationEvents;

import tools.jackson.databind.json.JsonMapper;

/**
 * Live-sharing data in the shared Valkey instance. Only touches keys built by
 * {@link LocationRedisKeys}, all under "location:", plus plain XADDs to the realtime-events stream.
 * Values are JSON.
 *
 * <p>Start, update and stop each run as one Lua script that makes the change and adds the matching
 * event (see {@link LocationEvents}) to the stream. Valkey runs one script at a time, so:
 * <ul>
 * <li>an update can never write a position after a stop removed the session (no leftover position), and</li>
 * <li>for one session the stream always reads STARTED, then UPDATED..., then STOPPED, on any number of
 *     Location Service instances.</li>
 * </ul>
 * The XADD uses redis.pcall: if only the event fails, the change still succeeds. The stream is never
 * trimmed here; notification-service owns its retention.
 */
@Repository
public class LiveLocationRepository {

    // KEYS: session, stopped marker, group index, stream
    // ARGV: session JSON, TTL ms, userId, expiresAt ms, type, target, payload
    private static final RedisScript<Long> START = RedisScript.of("""
            if not redis.call('SET', KEYS[1], ARGV[1], 'NX', 'PX', ARGV[2]) then
              return 0
            end
            redis.call('DEL', KEYS[2])
            redis.call('ZADD', KEYS[3], ARGV[4], ARGV[3])
            -- the index lives as long as its longest-running member
            local last = redis.call('ZRANGE', KEYS[3], -1, -1, 'WITHSCORES')
            redis.call('PEXPIREAT', KEYS[3], math.floor(tonumber(last[2])))
            redis.pcall('XADD', KEYS[4], '*', 'type', ARGV[5], 'target', ARGV[6], 'payload', ARGV[7])
            return 1
            """, Long.class);

    // KEYS: session, live position, publish throttle, stream
    // ARGV: sessionId, position JSON, throttle ms, type, target, payload
    private static final RedisScript<Long> UPDATE = RedisScript.of("""
            local session = redis.call('GET', KEYS[1])
            if not session or not string.find(session, ARGV[1], 1, true) then
              return 0
            end
            local ttl = redis.call('PTTL', KEYS[1])
            if ttl <= 0 then
              return 0
            end
            redis.call('SET', KEYS[2], ARGV[2], 'PX', ttl)
            if redis.call('SET', KEYS[3], '1', 'NX', 'PX', ARGV[3]) then
              redis.pcall('XADD', KEYS[4], '*', 'type', ARGV[4], 'target', ARGV[5], 'payload', ARGV[6])
            end
            return 1
            """, Long.class);

    // KEYS: session, live position, group index, stopped marker, stream
    // ARGV: sessionId, userId, type, target, payload
    private static final RedisScript<Long> STOP = RedisScript.of("""
            local session = redis.call('GET', KEYS[1])
            if not session or not string.find(session, ARGV[1], 1, true) then
              return 0
            end
            local ttl = redis.call('PTTL', KEYS[1])
            redis.call('DEL', KEYS[1], KEYS[2])
            redis.call('ZREM', KEYS[3], ARGV[2])
            if ttl > 0 then
              redis.call('SET', KEYS[4], '1', 'PX', ttl)
            end
            redis.pcall('XADD', KEYS[5], '*', 'type', ARGV[3], 'target', ARGV[4], 'payload', ARGV[5])
            return 1
            """, Long.class);

    private final StringRedisTemplate redis;
    private final JsonMapper json;
    private final String eventStream;
    private final Duration updateEventInterval;

    public LiveLocationRepository(StringRedisTemplate redis, JsonMapper json,
                                  @Value("${location.realtime.stream}") String eventStream,
                                  @Value("${location.realtime.update-event-interval}") Duration updateEventInterval) {
        this.redis = redis;
        this.json = json;
        this.eventStream = eventStream;
        this.updateEventInterval = updateEventInterval;
    }

    /**
     * Saves a new session for its user and group, expiring after {@code ttl}, adds the user to the
     * group's sharing index and publishes LOCATION_SHARING_STARTED. Atomic against duplicates (SET NX):
     * returns false, and changes and publishes nothing, if the user already has a session in that group.
     */
    public boolean saveNewSession(LocationSharingSession session, Duration ttl) {
        UUID groupId = session.getGroupId();
        UUID userId = session.getUserId();

        return run(START,
                List.of(LocationRedisKeys.session(groupId, userId), LocationRedisKeys.stopped(groupId, userId),
                        LocationRedisKeys.groupSharing(groupId), eventStream),
                json.writeValueAsString(session), String.valueOf(ttl.toMillis()), userId.toString(),
                String.valueOf(session.getExpiresAt().toEpochMilli()),
                LocationEvents.SHARING_STARTED, LocationEvents.target(groupId),
                json.writeValueAsString(LocationEvents.SharingStarted.of(session)));
    }

    public Optional<LocationSharingSession> findSession(UUID groupId, UUID userId) {
        return Optional.ofNullable(redis.opsForValue().get(LocationRedisKeys.session(groupId, userId)))
                .map(value -> json.readValue(value, LocationSharingSession.class));
    }

    /** Whether the user stopped their session in this group before it would have expired. */
    public boolean isStopped(UUID groupId, UUID userId) {
        return Boolean.TRUE.equals(redis.hasKey(LocationRedisKeys.stopped(groupId, userId)));
    }

    /**
     * Overwrites the user's latest position, for the time the session has left, but only while that
     * same session still exists. Publishes LIVE_LOCATION_UPDATED at most once per
     * {@code location.realtime.update-event-interval} per session; the position is saved every time.
     *
     * @return false if the session was stopped, expired or replaced: nothing was written or published
     */
    public boolean saveLiveLocation(LocationSharingSession session, LiveLocation location) {
        UUID groupId = session.getGroupId();
        UUID userId = session.getUserId();

        return run(UPDATE,
                List.of(LocationRedisKeys.session(groupId, userId), LocationRedisKeys.liveLocation(groupId, userId),
                        LocationRedisKeys.publishThrottle(session.getSessionId()), eventStream),
                session.getSessionId().toString(), json.writeValueAsString(location),
                String.valueOf(updateEventInterval.toMillis()),
                LocationEvents.LOCATION_UPDATED, LocationEvents.target(groupId),
                json.writeValueAsString(LocationEvents.LocationUpdated.of(session, location)));
    }

    public Optional<LiveLocation> findLiveLocation(UUID groupId, UUID userId) {
        return Optional.ofNullable(redis.opsForValue().get(LocationRedisKeys.liveLocation(groupId, userId)))
                .map(value -> json.readValue(value, LiveLocation.class));
    }

    /**
     * Ends sharing: removes the session, the latest position and the index entry, and publishes
     * LOCATION_SHARING_STOPPED. Leaves a "stopped" marker until the session would have expired, so
     * later updates can be told apart from a session that never existed.
     *
     * @return false if that session no longer exists (already stopped, expired or replaced)
     */
    public boolean removeSharing(LocationSharingSession session) {
        UUID groupId = session.getGroupId();
        UUID userId = session.getUserId();

        return run(STOP,
                List.of(LocationRedisKeys.session(groupId, userId), LocationRedisKeys.liveLocation(groupId, userId),
                        LocationRedisKeys.groupSharing(groupId), LocationRedisKeys.stopped(groupId, userId),
                        eventStream),
                session.getSessionId().toString(), userId.toString(),
                LocationEvents.SHARING_STOPPED, LocationEvents.target(groupId),
                json.writeValueAsString(LocationEvents.SharingStopped.of(session)));
    }

    /**
     * Users whose session in the group has not expired at {@code now}, with when it expires, soonest
     * first. Entries that have expired are removed from the index first (Valkey cannot expire single
     * members of a sorted set).
     */
    public Map<UUID, Instant> findActiveSessionExpiries(UUID groupId, Instant now) {
        String index = LocationRedisKeys.groupSharing(groupId);
        double nowMillis = now.toEpochMilli();

        redis.opsForZSet().removeRangeByScore(index, 0, nowMillis);
        Set<TypedTuple<String>> members = redis.opsForZSet().rangeByScoreWithScores(index, nowMillis, Double.MAX_VALUE);

        Map<UUID, Instant> expiries = new LinkedHashMap<>();
        if (members != null) {
            for (TypedTuple<String> member : members) {
                if (member.getValue() != null && member.getScore() != null) {
                    expiries.put(UUID.fromString(member.getValue()), Instant.ofEpochMilli(member.getScore().longValue()));
                }
            }
        }
        return expiries;
    }

    /** The latest positions of these users in the group; users with no position yet are left out. */
    public List<LiveLocation> findLiveLocations(UUID groupId, Collection<UUID> userIds) {
        if (userIds.isEmpty()) {
            return List.of();
        }
        List<String> values = redis.opsForValue().multiGet(
                userIds.stream().map(userId -> LocationRedisKeys.liveLocation(groupId, userId)).toList());
        if (values == null) {
            return List.of();
        }
        return values.stream()
                .filter(Objects::nonNull)
                .map(value -> json.readValue(value, LiveLocation.class))
                .toList();
    }

    private boolean run(RedisScript<Long> script, List<String> keys, Object... args) {
        return Long.valueOf(1).equals(redis.execute(script, keys, args));
    }
}
