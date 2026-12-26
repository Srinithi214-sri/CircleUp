package com.circleup.location_service.repository;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.domain.Range;
import org.springframework.data.redis.connection.RedisStandaloneConfiguration;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.data.redis.connection.stream.MapRecord;
import org.springframework.data.redis.core.StringRedisTemplate;

import com.circleup.location_service.config.LocationRedisKeys;
import com.circleup.location_service.model.LiveLocation;
import com.circleup.location_service.model.LocationSharingSession;
import com.circleup.location_service.model.OneTimeLocationPin;
import com.circleup.location_service.realtime.LocationEvents;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Valkey tests for LiveLocationRepository (including its Lua scripts) and LocationPinRepository.
 * Runs against the shared Valkey on localhost:6379 and is skipped when it is not reachable.
 * Uses random IDs and a random test stream instead of circleup:realtime-events, so it only creates
 * keys of its own, and deletes exactly those afterwards.
 */
class LiveLocationRepositoryTest {

    private static final String REAL_STREAM = "circleup:realtime-events";

    private final List<String> createdKeys = new ArrayList<>();
    private final JsonMapper json = JsonMapper.builder().build();
    private final String stream = "test:location-events:" + UUID.randomUUID();
    private LettuceConnectionFactory connectionFactory;
    private StringRedisTemplate redis;
    private LiveLocationRepository repository;
    private LocationPinRepository pinRepository;

    @BeforeEach
    void connect() {
        assumeTrue(valkeyReachable(), "Valkey is not reachable on localhost:6379");
        assertThat(stream).isNotEqualTo(REAL_STREAM);
        createdKeys.add(stream);
        connectionFactory = new LettuceConnectionFactory(new RedisStandaloneConfiguration("localhost", 6379));
        connectionFactory.afterPropertiesSet();
        redis = new StringRedisTemplate(connectionFactory);
        repository = repository(Duration.ofSeconds(5));
        pinRepository = new LocationPinRepository(redis, json);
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
        assertThat(redis.getExpire(LocationRedisKeys.groupSharing(group))).isBetween(1L, 300L);

        assertThat(repository.saveLiveLocation(session, new LiveLocation(user, group, 12.5, 77.5, Instant.now()))).isTrue();
        assertThat(repository.findActiveSessionExpiries(group, Instant.now()))
                .containsExactly(java.util.Map.entry(user, session.getExpiresAt().truncatedTo(ChronoUnit.MILLIS)));
        assertThat(repository.findLiveLocations(group, List.of(user)))
                .extracting(LiveLocation::getLatitude).containsExactly(12.5);

        assertThat(repository.removeSharing(session)).isTrue();
        assertThat(repository.findSession(group, user)).isEmpty();
        assertThat(repository.findLiveLocation(group, user)).isEmpty();
        assertThat(repository.isStopped(group, user)).isTrue();
        assertThat(repository.findActiveSessionExpiries(group, Instant.now())).isEmpty();
        // The refused second start published nothing
        assertThat(types()).containsExactly(
                LocationEvents.SHARING_STARTED, LocationEvents.LOCATION_UPDATED, LocationEvents.SHARING_STOPPED);
    }

    @Test
    void eachChangeAddsItsEventToTheStreamWithTheAgreedFields() {
        UUID group = UUID.randomUUID();
        UUID user = UUID.randomUUID();
        LocationSharingSession session = session(user, group, Duration.ofMinutes(5));
        LiveLocation location = new LiveLocation(user, group, 12.97, 77.59, Instant.now());

        repository.saveNewSession(session, Duration.ofMinutes(5));
        repository.saveLiveLocation(session, location);
        repository.removeSharing(session);

        List<MapRecord<String, Object, Object>> events = events();
        assertThat(events).hasSize(3);
        for (MapRecord<String, Object, Object> event : events) {
            // notification-service's contract: exactly type, target and payload (a JSON string)
            assertThat(event.getValue()).containsOnlyKeys("type", "target", "payload");
            assertThat(event.getValue().get("target")).isEqualTo("group:" + group);
        }

        JsonNode started = payload(events.get(0));
        assertThat(events.get(0).getValue().get("type")).isEqualTo("LOCATION_SHARING_STARTED");
        assertIds(started, session);
        assertThat(started.get("startedAt").asString()).isEqualTo(session.getStartedAt().toString());
        assertThat(started.get("expiresAt").asString()).isEqualTo(session.getExpiresAt().toString());

        JsonNode updated = payload(events.get(1));
        assertThat(events.get(1).getValue().get("type")).isEqualTo("LIVE_LOCATION_UPDATED");
        assertIds(updated, session);
        assertThat(updated.get("latitude").asDouble()).isEqualTo(12.97);
        assertThat(updated.get("longitude").asDouble()).isEqualTo(77.59);
        assertThat(updated.get("updatedAt").asString()).isEqualTo(location.getUpdatedAt().toString());
        assertThat(updated.get("expiresAt").asString()).isEqualTo(session.getExpiresAt().toString());

        JsonNode stopped = payload(events.get(2));
        assertThat(events.get(2).getValue().get("type")).isEqualTo("LOCATION_SHARING_STOPPED");
        assertIds(stopped, session);
        assertThat(stopped.get("reason").asString()).isEqualTo("STOPPED");
    }

    @Test
    void updatesArePublishedAtMostOncePerIntervalButAlwaysSaved() throws InterruptedException {
        LiveLocationRepository shortInterval = repository(Duration.ofMillis(500));
        UUID group = UUID.randomUUID();
        UUID user = UUID.randomUUID();
        LocationSharingSession session = session(user, group, Duration.ofMinutes(5));
        shortInterval.saveNewSession(session, Duration.ofMinutes(5));

        assertThat(shortInterval.saveLiveLocation(session, new LiveLocation(user, group, 1, 1, Instant.now()))).isTrue();
        assertThat(shortInterval.saveLiveLocation(session, new LiveLocation(user, group, 2, 2, Instant.now()))).isTrue();
        // Saved, but not published: still inside the interval
        assertThat(shortInterval.findLiveLocation(group, user)).get().extracting(LiveLocation::getLatitude).isEqualTo(2.0);
        assertThat(types()).containsExactly(LocationEvents.SHARING_STARTED, LocationEvents.LOCATION_UPDATED);

        Thread.sleep(700);
        shortInterval.saveLiveLocation(session, new LiveLocation(user, group, 3, 3, Instant.now()));

        assertThat(types()).containsExactly(
                LocationEvents.SHARING_STARTED, LocationEvents.LOCATION_UPDATED, LocationEvents.LOCATION_UPDATED);
        assertThat(events().stream().skip(1).map(event -> payload(event).get("latitude").asDouble()))
                .containsExactly(1.0, 3.0);
    }

    @Test
    void anUpdateAfterAStopWritesAndPublishesNothing() {
        UUID group = UUID.randomUUID();
        UUID user = UUID.randomUUID();
        LocationSharingSession session = session(user, group, Duration.ofMinutes(5));
        repository.saveNewSession(session, Duration.ofMinutes(5));
        repository.removeSharing(session);

        // An update that read the session before the stop arrives after it
        assertThat(repository.saveLiveLocation(session, new LiveLocation(user, group, 1, 1, Instant.now()))).isFalse();
        assertThat(repository.removeSharing(session)).as("a second stop").isFalse();

        assertThat(repository.findLiveLocation(group, user)).as("no leftover position").isEmpty();
        assertThat(types()).containsExactly(LocationEvents.SHARING_STARTED, LocationEvents.SHARING_STOPPED);
    }

    @Test
    void anUpdateOrStopForAReplacedSessionIsRefused() {
        UUID group = UUID.randomUUID();
        UUID user = UUID.randomUUID();
        LocationSharingSession first = session(user, group, Duration.ofMinutes(5));
        LocationSharingSession second = session(user, group, Duration.ofMinutes(5));
        repository.saveNewSession(first, Duration.ofMinutes(5));
        repository.removeSharing(first);
        repository.saveNewSession(second, Duration.ofMinutes(5));

        assertThat(repository.saveLiveLocation(first, new LiveLocation(user, group, 1, 1, Instant.now()))).isFalse();
        assertThat(repository.removeSharing(first)).isFalse();

        assertThat(repository.findLiveLocation(group, user)).isEmpty();
        assertThat(repository.findSession(group, user)).get()
                .extracting(LocationSharingSession::getSessionId).isEqualTo(second.getSessionId());
        assertThat(repository.isStopped(group, user)).as("the new start cleared the marker").isFalse();
    }

    @Test
    void thePositionAndStoppedMarkerLastOnlyAsLongAsTheSession() {
        UUID group = UUID.randomUUID();
        UUID user = UUID.randomUUID();
        LocationSharingSession session = session(user, group, Duration.ofMinutes(5));
        repository.saveNewSession(session, Duration.ofMinutes(5));
        repository.saveLiveLocation(session, new LiveLocation(user, group, 1, 1, Instant.now()));

        long sessionTtl = redis.getExpire(LocationRedisKeys.session(group, user), TimeUnit.MILLISECONDS);
        long positionTtl = redis.getExpire(LocationRedisKeys.liveLocation(group, user), TimeUnit.MILLISECONDS);
        assertThat(positionTtl).isPositive().isLessThanOrEqualTo(sessionTtl);
        assertThat(redis.getExpire(LocationRedisKeys.publishThrottle(session.getSessionId()), TimeUnit.MILLISECONDS))
                .isBetween(1L, 5_000L);

        repository.removeSharing(session);
        assertThat(redis.getExpire(LocationRedisKeys.stopped(group, user), TimeUnit.MILLISECONDS))
                .isPositive().isLessThanOrEqualTo(sessionTtl);
    }

    @Test
    void expiredSessionsDisappearFromTheGroup() throws InterruptedException {
        UUID group = UUID.randomUUID();
        UUID user = UUID.randomUUID();
        LocationSharingSession session = session(user, group, Duration.ofSeconds(1));

        repository.saveNewSession(session, Duration.ofSeconds(1));
        repository.saveLiveLocation(session, new LiveLocation(user, group, 1, 1, Instant.now()));
        Thread.sleep(1500);

        assertThat(repository.findSession(group, user)).isEmpty();
        assertThat(repository.findActiveSessionExpiries(group, Instant.now())).isEmpty();
        assertThat(repository.findLiveLocations(group, List.of(user))).isEmpty();
        assertThat(repository.saveLiveLocation(session, new LiveLocation(user, group, 2, 2, Instant.now()))).isFalse();
    }

    @Test
    void locationsAreKeptPerGroup() {
        UUID group = UUID.randomUUID();
        UUID otherGroup = UUID.randomUUID();
        UUID user = UUID.randomUUID();
        LocationSharingSession session = session(user, group, Duration.ofMinutes(5));

        repository.saveNewSession(session, Duration.ofMinutes(5));
        repository.saveLiveLocation(session, new LiveLocation(user, group, 1, 1, Instant.now()));
        track(user, otherGroup);

        assertThat(repository.findActiveSessionExpiries(otherGroup, Instant.now())).isEmpty();
        assertThat(repository.findLiveLocations(otherGroup, List.of(user))).isEmpty();
        assertThat(repository.findActiveSessionExpiries(group, Instant.now())).containsOnlyKeys(user);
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

    private LiveLocationRepository repository(Duration updateEventInterval) {
        return new LiveLocationRepository(redis, json, stream, updateEventInterval);
    }

    private List<MapRecord<String, Object, Object>> events() {
        List<MapRecord<String, Object, Object>> events = redis.opsForStream().range(stream, Range.unbounded());
        return events == null ? List.of() : events;
    }

    private List<Object> types() {
        return events().stream().map(event -> event.getValue().get("type")).toList();
    }

    private JsonNode payload(MapRecord<String, Object, Object> event) {
        return json.readTree((String) event.getValue().get("payload"));
    }

    private static void assertIds(JsonNode payload, LocationSharingSession session) {
        assertThat(payload.get("sessionId").asString()).isEqualTo(session.getSessionId().toString());
        assertThat(payload.get("groupId").asString()).isEqualTo(session.getGroupId().toString());
        assertThat(payload.get("userId").asString()).isEqualTo(session.getUserId().toString());
    }

    @Test
    void deleteUserPinsRemovesOnlyThatUsersPinsInThatGroupUpToTheGivenTime() {
        UUID group = UUID.randomUUID();
        UUID otherGroup = UUID.randomUUID();
        UUID user = UUID.randomUUID();
        OneTimeLocationPin first = pin(group, Duration.ofHours(24));
        OneTimeLocationPin second = pin(group, Duration.ofHours(24));
        OneTimeLocationPin someoneElses = pin(group, Duration.ofHours(24));
        OneTimeLocationPin inOtherGroup = pin(otherGroup, Duration.ofHours(24));
        OneTimeLocationPin later = pin(group, Duration.ofHours(24));
        first.setUserId(user);
        second.setUserId(user);
        inOtherGroup.setUserId(user);
        later.setUserId(user);
        Instant cutoff = first.getCreatedAt().plusSeconds(1);
        later.setCreatedAt(cutoff.plusSeconds(1));
        List.of(first, second, someoneElses, inOtherGroup, later).forEach(pinRepository::save);

        assertThat(pinRepository.deleteUserPins(group, user, cutoff)).isEqualTo(2);

        assertThat(pinRepository.findActivePins(group, Instant.now()))
                .extracting(OneTimeLocationPin::getPinId)
                .containsExactlyInAnyOrder(someoneElses.getPinId(), later.getPinId());
        assertThat(redis.hasKey(LocationRedisKeys.pin(first.getPinId()))).isFalse();
        assertThat(redis.opsForZSet().score(LocationRedisKeys.groupPins(group), first.getPinId().toString())).isNull();
        assertThat(pinRepository.findActivePins(otherGroup, Instant.now()))
                .extracting(OneTimeLocationPin::getPinId).containsExactly(inOtherGroup.getPinId());
        // Nothing left to delete: a repeated event is harmless
        assertThat(pinRepository.deleteUserPins(group, user, cutoff)).isZero();
    }

    private OneTimeLocationPin pin(UUID group, Duration lifetime) {
        UUID pinId = UUID.randomUUID();
        createdKeys.addAll(List.of(LocationRedisKeys.pin(pinId), LocationRedisKeys.groupPins(group)));
        Instant now = Instant.now().truncatedTo(ChronoUnit.MILLIS);
        return new OneTimeLocationPin(pinId, UUID.randomUUID(), group, 12.9, 77.6, now, now.plus(lifetime));
    }

    private LocationSharingSession session(UUID user, UUID group, Duration duration) {
        track(user, group);
        UUID sessionId = UUID.randomUUID();
        createdKeys.add(LocationRedisKeys.publishThrottle(sessionId));
        Instant now = Instant.now();
        return new LocationSharingSession(sessionId, user, group, now, now.plus(duration), true);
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
