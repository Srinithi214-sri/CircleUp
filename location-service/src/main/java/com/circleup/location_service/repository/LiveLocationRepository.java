package com.circleup.location_service.repository;

import java.time.Duration;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ZSetOperations.TypedTuple;
import org.springframework.stereotype.Repository;

import com.circleup.location_service.config.LocationRedisKeys;
import com.circleup.location_service.model.LiveLocation;
import com.circleup.location_service.model.LocationSharingSession;

import tools.jackson.databind.json.JsonMapper;

/**
 * Live-sharing data in the shared Valkey instance. Only touches keys built by
 * {@link LocationRedisKeys}, all under "location:". Values are JSON.
 */
@Repository
public class LiveLocationRepository {

    private final StringRedisTemplate redis;
    private final JsonMapper json;

    public LiveLocationRepository(StringRedisTemplate redis, JsonMapper json) {
        this.redis = redis;
        this.json = json;
    }

    /**
     * Saves a new session for its user and group, expiring after {@code ttl}, and adds the user to
     * the group's sharing index. Atomic against duplicates (SET NX): returns false, and changes
     * nothing, if the user already has a session in that group.
     */
    public boolean saveNewSession(LocationSharingSession session, Duration ttl) {
        UUID groupId = session.getGroupId();
        UUID userId = session.getUserId();

        Boolean created = redis.opsForValue()
                .setIfAbsent(LocationRedisKeys.session(groupId, userId), json.writeValueAsString(session), ttl);
        if (!Boolean.TRUE.equals(created)) {
            return false;
        }
        redis.delete(LocationRedisKeys.stopped(groupId, userId));

        String index = LocationRedisKeys.groupSharing(groupId);
        redis.opsForZSet().add(index, userId.toString(), session.getExpiresAt().toEpochMilli());
        expireIndexWithLastMember(index);
        return true;
    }

    public Optional<LocationSharingSession> findSession(UUID groupId, UUID userId) {
        return Optional.ofNullable(redis.opsForValue().get(LocationRedisKeys.session(groupId, userId)))
                .map(value -> json.readValue(value, LocationSharingSession.class));
    }

    /** Whether the user stopped their session in this group before it would have expired. */
    public boolean isStopped(UUID groupId, UUID userId) {
        return Boolean.TRUE.equals(redis.hasKey(LocationRedisKeys.stopped(groupId, userId)));
    }

    /** Overwrites the user's latest position; {@code ttl} is what is left of the session. */
    public void saveLiveLocation(LiveLocation location, Duration ttl) {
        redis.opsForValue().set(
                LocationRedisKeys.liveLocation(location.getGroupId(), location.getUserId()),
                json.writeValueAsString(location),
                ttl);
    }

    public Optional<LiveLocation> findLiveLocation(UUID groupId, UUID userId) {
        return Optional.ofNullable(redis.opsForValue().get(LocationRedisKeys.liveLocation(groupId, userId)))
                .map(value -> json.readValue(value, LiveLocation.class));
    }

    /**
     * Ends sharing: removes the session, the latest position and the index entry. Leaves a
     * "stopped" marker until the session would have expired ({@code remaining}), so later updates
     * can be told apart from a session that never existed.
     */
    public void removeSharing(UUID groupId, UUID userId, Duration remaining) {
        redis.delete(List.of(
                LocationRedisKeys.session(groupId, userId),
                LocationRedisKeys.liveLocation(groupId, userId)));
        redis.opsForZSet().remove(LocationRedisKeys.groupSharing(groupId), userId.toString());

        if (remaining.isPositive()) {
            redis.opsForValue().set(LocationRedisKeys.stopped(groupId, userId), "1", remaining);
        }
    }

    /**
     * Users whose session in the group has not expired at {@code now}. Entries that have expired are
     * removed from the index first (Valkey cannot expire single members of a sorted set).
     */
    public List<UUID> findActiveMemberIds(UUID groupId, Instant now) {
        String index = LocationRedisKeys.groupSharing(groupId);
        double nowMillis = now.toEpochMilli();

        redis.opsForZSet().removeRangeByScore(index, 0, nowMillis);
        Set<String> members = redis.opsForZSet().rangeByScore(index, nowMillis, Double.MAX_VALUE);
        return members == null ? List.of() : members.stream().map(UUID::fromString).toList();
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

    // The index lives as long as its longest-running member, so an abandoned group leaves nothing behind
    private void expireIndexWithLastMember(String index) {
        Set<TypedTuple<String>> last = redis.opsForZSet().reverseRangeWithScores(index, 0, 0);
        if (last != null && !last.isEmpty()) {
            Double expiresAtMillis = last.iterator().next().getScore();
            if (expiresAtMillis != null) {
                redis.expireAt(index, Instant.ofEpochMilli(expiresAtMillis.longValue()));
            }
        }
    }
}
