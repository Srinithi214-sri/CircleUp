package com.circleup.location_service.realtime;

import java.net.InetAddress;
import java.net.UnknownHostException;
import java.time.Duration;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.redis.connection.RedisConnectionFactory;
import org.springframework.data.redis.connection.stream.Consumer;
import org.springframework.data.redis.connection.stream.MapRecord;
import org.springframework.data.redis.connection.stream.ReadOffset;
import org.springframework.data.redis.connection.stream.StreamOffset;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.stream.StreamMessageListenerContainer;
import org.springframework.data.redis.stream.StreamMessageListenerContainer.StreamMessageListenerContainerOptions;
import org.springframework.data.redis.stream.StreamMessageListenerContainer.StreamReadRequest;

/**
 * Reads circleup:group-events with this service's own consumer group, the same way as
 * notification-service's GroupEventsConfiguration: one copy handles each event, and events published
 * while this service was down are handled when it starts again. The app still starts when Valkey is
 * down. Turned off in tests that start the whole application (location.group-events.enabled=false).
 */
@Configuration
@ConditionalOnProperty(name = "location.group-events.enabled", havingValue = "true", matchIfMissing = true)
public class GroupEventsConfiguration {

    private static final Logger log = LoggerFactory.getLogger(GroupEventsConfiguration.class);

    @Bean(destroyMethod = "stop")
    public StreamMessageListenerContainer<String, MapRecord<String, String, String>> groupEventsContainer(
            RedisConnectionFactory connectionFactory,
            StringRedisTemplate redis,
            GroupEventListener listener) throws UnknownHostException {

        createConsumerGroup(redis);

        StreamMessageListenerContainerOptions<String, MapRecord<String, String, String>> options =
                StreamMessageListenerContainerOptions.builder()
                        .pollTimeout(Duration.ofSeconds(1))
                        .build();
        StreamMessageListenerContainer<String, MapRecord<String, String, String>> container =
                StreamMessageListenerContainer.create(connectionFactory, options);

        // Every running copy needs its own name inside the consumer group
        Consumer consumer = Consumer.from(GroupEventListener.CONSUMER_GROUP, InetAddress.getLocalHost().getHostName());

        container.register(
                StreamReadRequest.builder(StreamOffset.create(GroupEventListener.STREAM, ReadOffset.lastConsumed()))
                        .consumer(consumer)
                        .autoAcknowledge(false) // the listener acknowledges after handling
                        .cancelOnError(error -> false)
                        .errorHandler(error -> waitAndRepair(redis, error))
                        .build(),
                listener);
        container.start();
        return container;
    }

    // Waiting stops the reader from retrying hundreds of times a second while Valkey is down
    private static void waitAndRepair(StringRedisTemplate redis, Throwable error) {
        log.warn("Could not read group events, trying again in 5 seconds: {}", error.getMessage());
        if (mentions(error, "NOGROUP")) {
            createConsumerGroup(redis);
        }
        try {
            Thread.sleep(5_000);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    // From "0", so removals published before the first start are handled too; the listener skips
    // sessions and pins created after each removal, so old events can't end a rejoined member's sharing
    private static void createConsumerGroup(StringRedisTemplate redis) {
        try {
            redis.opsForStream().createGroup(GroupEventListener.STREAM, ReadOffset.from("0"),
                    GroupEventListener.CONSUMER_GROUP);
        } catch (RuntimeException e) {
            if (!mentions(e, "BUSYGROUP")) { // BUSYGROUP: it already exists
                log.warn("Could not create the consumer group yet: {}", e.getMessage());
            }
        }
    }

    private static boolean mentions(Throwable error, String text) {
        for (Throwable t = error; t != null; t = t.getCause()) {
            if (t.getMessage() != null && t.getMessage().contains(text)) {
                return true;
            }
        }
        return false;
    }
}
