package com.example.chat.events;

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
 * Mirrors notification-service's GroupEventsConfiguration:
 * consumes circleup:group-events with its own consumer group ("chat-service").
 * Chat Service still starts cleanly when Valkey is down; reading resumes when it recovers.
 */
@Configuration
@ConditionalOnProperty(name = "circleup.events.enabled", havingValue = "true", matchIfMissing = true)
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

        String consumerName = InetAddress.getLocalHost().getHostName();
        Consumer consumer = Consumer.from(GroupEventListener.CONSUMER_GROUP, consumerName);

        container.register(
                StreamReadRequest.builder(StreamOffset.create(GroupEventListener.STREAM, ReadOffset.lastConsumed()))
                        .consumer(consumer)
                        .autoAcknowledge(false)
                        .cancelOnError(error -> false)
                        .errorHandler(error -> waitAndRepair(redis, error))
                        .build(),
                listener);
        container.start();
        return container;
    }

    private static void waitAndRepair(StringRedisTemplate redis, Throwable error) {
        log.warn("Could not read group events from Valkey, retrying in 5s: {}", error.getMessage());
        if (mentions(error, "NOGROUP")) {
            createConsumerGroup(redis);
        }
        try {
            Thread.sleep(5_000);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
        }
    }

    private static void createConsumerGroup(StringRedisTemplate redis) {
        try {
            redis.opsForStream().createGroup(
                    GroupEventListener.STREAM, ReadOffset.from("0"), GroupEventListener.CONSUMER_GROUP);
        } catch (RuntimeException exception) {
            if (!mentions(exception, "BUSYGROUP")) {
                log.warn("Could not create Valkey consumer group yet: {}", exception.getMessage());
            }
        }
    }

    private static boolean mentions(Throwable error, String text) {
        for (Throwable current = error; current != null; current = current.getCause()) {
            if (current.getMessage() != null && current.getMessage().contains(text)) {
                return true;
            }
        }
        return false;
    }
}
