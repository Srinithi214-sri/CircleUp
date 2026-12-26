package com.circleup.location_service.repository;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.connection.RedisStandaloneConfiguration;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.data.redis.core.StringRedisTemplate;

import com.circleup.location_service.config.LocationRedisKeys;
import com.circleup.location_service.model.LiveLocation;
import com.circleup.location_service.model.LocationSharingSession;
import com.circleup.location_service.model.OneTimeLocationPin;

import tools.jackson.databind.json.JsonMapper;

/**
 * Valkey tests for LiveLocationRepository and LocationPinRepository.
 * Runs against the shared Valkey on localhost:6379 and is skipped when it is not reachable.
 * Uses random IDs, so it only creates "location:" keys of its own, and deletes them afterwards.
 */
class LiveLocationRepositoryTest {

    private final List<String> createdKeys = new ArrayList<>();
    private LettuceConnectionFactory connectionFactory;
    private StringRedisTemplate redis;
    private LiveLocationRepository repository;
    private LocationPinRepository pinRepository;

    @BeforeEach
    void connect() {
        assumeTrue(valkeyReachable(), "Valkey is not reachable on localhost:6379");
        connectionFactory = new LettuceConnectionFactory(new RedisStandaloneConfiguration("localhost", 6379));
        connectionFactory.afterPropertiesSet();
        redis = new StringRedisTemplate(connectionFactory);
        repository = new LiveLocationRepository(redis, JsonMapper.builder().build());
        pinRepository = new LocationPinRepository(redis, JsonMapper.builder().build());
    }

    @AfterEach
    void cleanUp() {
        if (redis != null) {
            redis.delete(createdKeys);
            connectionFactory.destroy();
        }
    }

    @Test
    void startUpdateAndStop() {
        UUID group = UUID.randomUUID();
        UUID user = UUID.randomUUID();
        LocationSharingSession session = session(user, group, Duration.ofMinutes(5));

        assertThat(repository.saveNewSession(session, Duration.ofMinutes(5))).isTrue();
        assertThat(repository.saveNewSession(session(user, group, Duration.ofMinutes(5)), Duration.ofMinutes(5)))
                .as("a second session for the same user and group").isFalse();
        assertThat(repository.findSession(group, user)).get()
                .extracting(LocationSharingSession::getSessionId).isEqualTo(session.getSessionId());
        assertThat(redis.getExpire(LocationRedisKeys.session(group, user))).isBetween(1L, 300L);

        repository.saveLiveLocation(new LiveLocation(user, group, 12.5, 77.5, Instant.now()), Duration.ofMinutes(4));
        assertThat(repository.findActiveMemberIds(group, Instant.now())).containsExactly(user);
        assertThat(repository.findLiveLocations(group, List.of(user)))
                .extracting(LiveLocation::getLatitude).containsExactly(12.5);

        repository.removeSharing(group, user, Duration.ofMinutes(4));
        assertThat(repository.findSession(group, user)).isEmpty();
        assertThat(repository.findLiveLocation(group, user)).isEmpty();
        assertThat(repository.isStopped(group, user)).isTrue();
        assertThat(repository.findActiveMemberIds(group, Instant.now())).isEmpty();
    }

    @Test
    void expiredSessionsDisappearFromTheGroup() throws InterruptedException {
        UUID group = UUID.randomUUID();
        UUID user = UUID.randomUUID();

        repository.saveNewSession(session(user, group, Duration.ofSeconds(1)), Duration.ofSeconds(1));
        repository.saveLiveLocation(new LiveLocation(user, group, 1, 1, Instant.now()), Duration.ofSeconds(1));
        Thread.sleep(1500);

        assertThat(repository.findSession(group, user)).isEmpty();
        assertThat(repository.findActiveMemberIds(group, Instant.now())).isEmpty();
        assertThat(repository.findLiveLocations(group, List.of(user))).isEmpty();
    }

    @Test
    void locationsAreKeptPerGroup() {
        UUID group = UUID.randomUUID();
        UUID otherGroup = UUID.randomUUID();
        UUID user = UUID.randomUUID();

        repository.saveNewSession(session(user, group, Duration.ofMinutes(5)), Duration.ofMinutes(5));
        repository.saveLiveLocation(new LiveLocation(user, group, 1, 1, Instant.now()), Duration.ofMinutes(5));
        track(user, otherGroup);

        assertThat(repository.findActiveMemberIds(otherGroup, Instant.now())).isEmpty();
        assertThat(repository.findLiveLocations(otherGroup, List.of(user))).isEmpty();
        assertThat(repository.findActiveMemberIds(group, Instant.now())).containsExactly(user);
    }

    @Test
    void pinsExpireWith24HourTtlAndStayInTheirGroup() {
        UUID group = UUID.randomUUID();
        UUID otherGroup = UUID.randomUUID();
        OneTimeLocationPin first = pin(group, Duration.ofHours(24));
        OneTimeLocationPin second = pin(group, Duration.ofHours(24));
        OneTimeLocationPin elsewhere = pin(otherGroup, Duration.ofHours(24));
        pinRepository.save(first);
        pinRepository.save(second);
        pinRepository.save(elsewhere);

        // The Valkey TTL matches the stored expiresAt (24 h)
        assertThat(redis.getExpire(LocationRedisKeys.pin(first.getPinId()))).isBetween(86_390L, 86_400L);
        assertThat(pinRepository.findActivePins(group, Instant.now()))
                .extracting(OneTimeLocationPin::getPinId)
                .containsExactlyInAnyOrder(first.getPinId(), second.getPinId());
        assertThat(pinRepository.findActivePins(otherGroup, Instant.now()))
                .extracting(OneTimeLocationPin::getPinId).containsExactly(elsewhere.getPinId());
    }

    @Test
    void expiredPinsDisappearFromTheGroup() throws InterruptedException {
        UUID group = UUID.randomUUID();
        OneTimeLocationPin pin = pin(group, Duration.ofSeconds(1));
        pinRepository.save(pin);
        Thread.sleep(1500);

        assertThat(redis.hasKey(LocationRedisKeys.pin(pin.getPinId()))).isFalse();
        assertThat(pinRepository.findActivePins(group, Instant.now())).isEmpty();
        assertThat(redis.opsForZSet().size(LocationRedisKeys.groupPins(group))).isZero();
    }

    private OneTimeLocationPin pin(UUID group, Duration lifetime) {
        UUID pinId = UUID.randomUUID();
        createdKeys.addAll(List.of(LocationRedisKeys.pin(pinId), LocationRedisKeys.groupPins(group)));
        Instant now = Instant.now().truncatedTo(java.time.temporal.ChronoUnit.MILLIS);
        return new OneTimeLocationPin(pinId, UUID.randomUUID(), group, 12.9, 77.6, now, now.plus(lifetime));
    }

    private LocationSharingSession session(UUID user, UUID group, Duration duration) {
        track(user, group);
        Instant now = Instant.now();
        return new LocationSharingSession(UUID.randomUUID(), user, group, now, now.plus(duration), true);
    }

    private void track(UUID user, UUID group) {
        createdKeys.addAll(List.of(
                LocationRedisKeys.session(group, user),
                LocationRedisKeys.liveLocation(group, user),
                LocationRedisKeys.stopped(group, user),
                LocationRedisKeys.groupSharing(group)));
    }

    private static boolean valkeyReachable() {
        try (Socket socket = new Socket()) {
            socket.connect(new InetSocketAddress("localhost", 6379), 500);
            return true;
        } catch (IOException e) {
            return false;
        }
    }
}
