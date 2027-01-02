package com.circleup.call_service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.doNothing;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.verify;

import java.time.Duration;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.data.redis.connection.stream.StreamRecords;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.testcontainers.containers.GenericContainer;

// With a real Valkey (needs Docker)
class GroupEventsTest {

    private final UUID group = UUID.randomUUID();
    private final UUID user = UUID.randomUUID();
    private final CallService callService = mock(CallService.class);
    private final GenericContainer<?> valkey = new GenericContainer<>("valkey/valkey:8-alpine").withExposedPorts(6379);
    private LettuceConnectionFactory connection;
    private StringRedisTemplate redis;
    private GroupEvents groupEvents;

    @BeforeEach
    void start() throws Exception {
        valkey.start();
        connection = new LettuceConnectionFactory(valkey.getHost(), valkey.getMappedPort(6379));
        connection.afterPropertiesSet();
        connection.start();
        redis = new StringRedisTemplate(connection);
        groupEvents = new GroupEvents(callService, redis, connection);
        groupEvents.start();
    }

    @AfterEach
    void stop() {
        groupEvents.stop();
        connection.destroy();
        valkey.stop();
    }

    @Test
    void passesOnWhatIsAboutCalls() throws Exception {
        send(Map.of("type", "CALL_STARTED", "groupId", group.toString()));
        send(Map.of("type", "MEMBER_REMOVED", "groupId", "not an id"));
        send(Map.of("type", "MEMBER_ADDED", "groupId", group.toString(), "userId", user.toString()));
        send(Map.of("type", "MEMBER_REMOVED", "groupId", group.toString(), "userId", user.toString()));
        send(Map.of("type", "GROUP_DELETED", "groupId", group.toString()));

        verify(callService, timeout(10_000)).memberAdded(group, user);
        verify(callService, timeout(10_000)).memberRemoved(group, user);
        verify(callService, timeout(10_000)).circleDeleted(group);
        waitForUnfinished(0);
    }

    @Test
    void triesAgainWhatFailed() throws Exception {
        doThrow(new IllegalStateException("the database is down")).when(callService).memberRemoved(group, user);
        send(Map.of("type", "MEMBER_REMOVED", "groupId", group.toString(), "userId", user.toString()));
        verify(callService, timeout(10_000)).memberRemoved(group, user);
        waitForUnfinished(1);

        doNothing().when(callService).memberRemoved(group, user);
        groupEvents.retryUnfinished(Duration.ZERO);

        waitForUnfinished(0);
    }

    private void send(Map<String, String> fields) {
        redis.opsForStream().add(StreamRecords.string(fields).withStreamKey(GroupEvents.STREAM));
    }

    private void waitForUnfinished(long count) throws InterruptedException {
        for (int i = 0; i < 100 && unfinished() != count; i++) {
            Thread.sleep(100);
        }
        assertThat(unfinished()).isEqualTo(count);
    }

    private long unfinished() {
        return redis.opsForStream().pending(GroupEvents.STREAM, GroupEvents.CONSUMER_GROUP).getTotalPendingMessages();
    }
}
