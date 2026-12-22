package com.circleup.expense_service.groupevents;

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

//Starts reading group events when the app starts, on a thread of its own.
//The app still starts when Valkey is down: reading just begins once it is back.
//Turned off in the tests (circleup.events.enabled=false).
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
                        //Wait up to 1 second for new messages in each read
                        .pollTimeout(Duration.ofSeconds(1))
                        .build();
        StreamMessageListenerContainer<String, MapRecord<String, String, String>> container =
                StreamMessageListenerContainer.create(connectionFactory, options);

        //Every running copy of this service needs its own name inside the consumer group
        Consumer consumer = Consumer.from(GroupEventListener.CONSUMER_GROUP, InetAddress.getLocalHost().getHostName());

        container.register(
                //lastConsumed: messages this consumer group has not been given yet
                StreamReadRequest.builder(StreamOffset.create(GroupEventListener.STREAM, ReadOffset.lastConsumed()))
                        .consumer(consumer)
                        //The listener acknowledges each message itself, after handling it
                        .autoAcknowledge(false)
                        //Keep reading after an error, for example while Valkey restarts
                        .cancelOnError(error -> false)
                        .errorHandler(error -> waitAndRepair(redis, error))
                        .build(),
                listener);
        container.start();
        return container;
    }

    //Runs on the reading thread. Waiting here stops it from retrying hundreds of times a second while Valkey is down.
    private static void waitAndRepair(StringRedisTemplate redis, Throwable error) {
        log.warn("Could not read group events, trying again in 5 seconds: {}", error.getMessage());
        //NOGROUP: Valkey has no consumer group (it was emptied, or was down when this service started)
        if (mentions(error, "NOGROUP")) {
            createConsumerGroup(redis);
        }
        try {
            Thread.sleep(5_000);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    //Creates the consumer group (and the stream, if group-service has not published anything yet).
    //It starts at "0", the oldest message Valkey still has, so messages published before
    //this service ever started are not missed. Deleting a group's notifications twice does no harm.
    private static void createConsumerGroup(StringRedisTemplate redis) {
        try {
            redis.opsForStream().createGroup(GroupEventListener.STREAM, ReadOffset.from("0"),
                    GroupEventListener.CONSUMER_GROUP);
        } catch (RuntimeException e) {
            //BUSYGROUP: it already exists, which is normal from the second start on
            if (!mentions(e, "BUSYGROUP")) {
                log.warn("Could not create the consumer group yet: {}", e.getMessage());
            }
        }
    }

    //Whether the error or any error inside it contains the text
    private static boolean mentions(Throwable error, String text) {
        for (Throwable t = error; t != null; t = t.getCause()) {
            if (t.getMessage() != null && t.getMessage().contains(text)) {
                return true;
            }
        }
        return false;
    }
}
