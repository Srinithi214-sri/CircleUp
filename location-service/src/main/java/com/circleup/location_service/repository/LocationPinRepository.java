package com.circleup.location_service.repository;

import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

import org.springframework.data.redis.connection.RedisStringCommands.SetOption;
import org.springframework.data.redis.core.RedisCallback;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ZSetOperations.TypedTuple;
import org.springframework.data.redis.core.types.Expiration;
import org.springframework.data.redis.serializer.RedisSerializer;
import org.springframework.stereotype.Repository;

import com.circleup.location_service.config.LocationRedisKeys;
import com.circleup.location_service.model.OneTimeLocationPin;

import tools.jackson.databind.json.JsonMapper;

/**
 * One-time location pins in the shared Valkey instance. Only touches keys built by
 * {@link LocationRedisKeys}, all under "location:". Values are JSON.
 */
@Repository
public class LocationPinRepository {

    private final StringRedisTemplate redis;
    private final JsonMapper json;

    public LocationPinRepository(StringRedisTemplate redis, JsonMapper json) {
        this.redis = redis;
        this.json = json;
    }

    /**
     * Saves the pin so that Valkey deletes it at exactly its {@code expiresAt} (SET ... PXAT, one
     * command, millisecond precision), and adds it to its group's pin index.
     */
    public void save(OneTimeLocationPin pin) {
        RedisSerializer<String> strings = redis.getStringSerializer();
        byte[] key = strings.serialize(LocationRedisKeys.pin(pin.getPinId()));
        byte[] value = strings.serialize(json.writeValueAsString(pin));
        Expiration expiresAt = Expiration.unixTimestamp(pin.getExpiresAt().toEpochMilli(), TimeUnit.MILLISECONDS);

        redis.execute((RedisCallback<Boolean>) connection ->
                connection.stringCommands().set(key, value, expiresAt, SetOption.upsert()));

        String index = LocationRedisKeys.groupPins(pin.getGroupId());
        redis.opsForZSet().add(index, pin.getPinId().toString(), pin.getExpiresAt().toEpochMilli());
        expireIndexWithLastMember(index);
    }

    /**
     * The group's pins that have not expired at {@code now}, newest first. Expired entries are
     * removed from the index first (Valkey cannot expire single members of a sorted set).
     */
    public List<OneTimeLocationPin> findActivePins(UUID groupId, Instant now) {
        String index = LocationRedisKeys.groupPins(groupId);
        double nowMillis = now.toEpochMilli();

        redis.opsForZSet().removeRangeByScore(index, 0, nowMillis);
        Set<String> pinIds = redis.opsForZSet().reverseRangeByScore(index, nowMillis, Double.MAX_VALUE);
        if (pinIds == null || pinIds.isEmpty()) {
            return List.of();
        }

        List<String> values = redis.opsForValue().multiGet(
                pinIds.stream().map(pinId -> LocationRedisKeys.pin(UUID.fromString(pinId))).toList());
        if (values == null) {
            return List.of();
        }
        return values.stream()
                .filter(Objects::nonNull)
                .map(value -> json.readValue(value, OneTimeLocationPin.class))
                .toList();
    }

    /**
     * Deletes the user's active pins in the group created at or before {@code createdUpTo}: the pin
     * keys and their index entries. Other users' pins and other groups are not touched.
     *
     * @return how many pins were deleted
     */
    public int deleteUserPins(UUID groupId, UUID userId, Instant createdUpTo) {
        List<OneTimeLocationPin> pins = findActivePins(groupId, Instant.now()).stream()
                .filter(pin -> groupId.equals(pin.getGroupId()) && userId.equals(pin.getUserId()))
                .filter(pin -> !pin.getCreatedAt().isAfter(createdUpTo))
                .toList();
        if (pins.isEmpty()) {
            return 0;
        }
        redis.delete(pins.stream().map(pin -> LocationRedisKeys.pin(pin.getPinId())).toList());
        redis.opsForZSet().remove(LocationRedisKeys.groupPins(groupId),
                pins.stream().map(pin -> pin.getPinId().toString()).toArray());
        return pins.size();
    }

    // The index lives as long as its newest pin, so a quiet group leaves nothing behind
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
