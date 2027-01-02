package com.circleup.call_service;

import java.net.InetAddress;
import java.net.UnknownHostException;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.data.domain.Range;
import org.springframework.data.redis.connection.RedisConnectionFactory;
import org.springframework.data.redis.connection.stream.Consumer;
import org.springframework.data.redis.connection.stream.MapRecord;
import org.springframework.data.redis.connection.stream.PendingMessage;
import org.springframework.data.redis.connection.stream.ReadOffset;
import org.springframework.data.redis.connection.stream.StreamOffset;
import org.springframework.data.redis.core.StreamOperations;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.stream.StreamMessageListenerContainer;
import org.springframework.data.redis.stream.StreamMessageListenerContainer.StreamMessageListenerContainerOptions;
import org.springframework.data.redis.stream.StreamMessageListenerContainer.StreamReadRequest;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;

// Reads group-service's events from Valkey (circleup:group-events, see its GroupEventPublisher):
//   MEMBER_ADDED    shows them the calls going on in the circle
//   MEMBER_REMOVED  takes that person out of the circle's calls
//   GROUP_DELETED   ends the circle's calls and deletes its call history
// Handling one twice does no harm, so an event that failed is simply tried again later.
@Component
@ConditionalOnProperty(name = "call.group-events.enabled", havingValue = "true", matchIfMissing = true)
public class GroupEvents {

    static final String STREAM = "circleup:group-events";
    static final String CONSUMER_GROUP = "call-service";

    private static final Duration WAIT_BEFORE_RETRY = Duration.ofMinutes(1);
    private static final Duration GIVE_UP_AFTER = Duration.ofDays(1);

    private static final Logger log = LoggerFactory.getLogger(GroupEvents.class);

    private final CallService callService;
    private final StringRedisTemplate redis;
    private final RedisConnectionFactory connectionFactory;
    private StreamMessageListenerContainer<String, MapRecord<String, String, String>> container;

    public GroupEvents(CallService callService, StringRedisTemplate redis, RedisConnectionFactory connectionFactory) {
        this.callService = callService;
        this.redis = redis;
        this.connectionFactory = connectionFactory;
    }

    // Reads on a thread of its own. This service still starts when Valkey is down; reading begins once it is back.
    @PostConstruct
    void start() throws UnknownHostException {
        createConsumerGroup();
        container = StreamMessageListenerContainer.create(connectionFactory,
                StreamMessageListenerContainerOptions.builder().pollTimeout(Duration.ofSeconds(1)).build());
        container.register(
                StreamReadRequest.builder(StreamOffset.create(STREAM, ReadOffset.lastConsumed()))
                        .consumer(Consumer.from(CONSUMER_GROUP, InetAddress.getLocalHost().getHostName()))
                        .autoAcknowledge(false)
                        .cancelOnError(error -> false)
                        .errorHandler(this::waitAndRepair)
                        .build(),
                this::handle);
        container.start();
    }

    @PreDestroy
    void stop() {
        container.stop();
    }

    void handle(MapRecord<String, String, String> message) {
        Map<String, String> fields = message.getValue();
        try {
            switch (String.valueOf(fields.get("type"))) {
                case "MEMBER_ADDED" -> callService.memberAdded(
                        UUID.fromString(fields.get("groupId")), UUID.fromString(fields.get("userId")));
                case "MEMBER_REMOVED" -> callService.memberRemoved(
                        UUID.fromString(fields.get("groupId")), UUID.fromString(fields.get("userId")));
                case "GROUP_DELETED" -> callService.circleDeleted(UUID.fromString(fields.get("groupId")));
                default -> {
                    // Not about calls (or written by this service itself)
                }
            }
        } catch (IllegalArgumentException | NullPointerException e) {
            log.error("Skipping a group event that cannot be read: {}", fields, e);
        } catch (RuntimeException e) {
            log.warn("Could not handle group event {}, trying again later: {}", message.getId(), e.toString());
            return; // Not acknowledged, so it stays on Valkey's pending list for retryUnfinished
        }
        redis.opsForStream().acknowledge(CONSUMER_GROUP, message);
    }

    @Scheduled(initialDelayString = "PT30S", fixedDelayString = "PT30S")
    void retryUnfinished() {
        try {
            retryUnfinished(WAIT_BEFORE_RETRY);
        } catch (RuntimeException e) {
            log.warn("Could not look for unfinished group events, trying again in 30 seconds: {}", e.getMessage());
        }
    }

    void retryUnfinished(Duration waited) {
        StreamOperations<String, String, String> streams = redis.opsForStream();
        for (PendingMessage pending : streams.pending(STREAM, CONSUMER_GROUP, Range.unbounded(), 500)) {
            if (pending.getElapsedTimeSinceLastDelivery().compareTo(waited) < 0) {
                continue; // Another copy may still be working on it
            }
            List<MapRecord<String, String, String>> claimed =
                    streams.claim(STREAM, CONSUMER_GROUP, "retry", waited, pending.getId());
            for (MapRecord<String, String, String> message : claimed) {
                if (System.currentTimeMillis() - pending.getId().getTimestamp() > GIVE_UP_AFTER.toMillis()) {
                    log.error("Giving up on group event {}: {}", pending.getId(), message.getValue());
                    streams.acknowledge(CONSUMER_GROUP, message);
                } else {
                    handle(message);
                }
            }
        }
    }

    // Runs on the reading thread. Waiting stops it from retrying hundreds of times a second while Valkey is down.
    private void waitAndRepair(Throwable error) {
        log.warn("Could not read group events, trying again in 5 seconds: {}", error.getMessage());
        createConsumerGroup();
        try {
            Thread.sleep(5_000);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    // Starts at the newest message: older ones are about people who are not in a call now
    private void createConsumerGroup() {
        try {
            redis.opsForStream().createGroup(STREAM, ReadOffset.latest(), CONSUMER_GROUP);
        } catch (RuntimeException e) {
            // Usually BUSYGROUP: it already exists, which is normal from the second start on
            log.debug("Did not create the consumer group: {}", e.getMessage());
        }
    }
}
