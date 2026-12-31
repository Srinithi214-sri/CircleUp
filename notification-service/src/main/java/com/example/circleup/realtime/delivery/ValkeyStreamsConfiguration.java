package com.example.circleup.realtime.delivery;

import java.time.Duration;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.redis.connection.RedisConnectionFactory;
import org.springframework.data.redis.connection.stream.MapRecord;
import org.springframework.data.redis.connection.stream.ReadOffset;
import org.springframework.data.redis.connection.stream.StreamOffset;
import org.springframework.data.redis.stream.StreamMessageListenerContainer;
import org.springframework.data.redis.stream.StreamMessageListenerContainer.StreamMessageListenerContainerOptions;
import org.springframework.data.redis.stream.StreamMessageListenerContainer.StreamReadRequest;

//Starts reading circleup:realtime-events and circleup:group-events when the app starts, each on a thread of its own.
//Turned off in the tests (circleup.events.enabled=false), which call the listeners directly instead.
//
//Why no consumer group (unlike events/GroupEventsConfiguration): a consumer group hands each message to ONE reader.
//Here every running copy of this service must see EVERY message, because each copy only holds its own
//browsers' connections. So each copy reads the streams on its own, starting from the newest message,
//like a radio listener tuning in. Messages published while a copy was down are not replayed: they were
//"live" updates, and the browser reloads its data when it reconnects anyway.
//
//So circleup:group-events is read twice by this app, on purpose:
//  events/GroupEventListener          consumer group: ONE copy deletes the group's notifications, and catches
//                                     up after downtime (deleting rows must happen, but only once)
//  realtime/delivery/GroupAccessListener  every copy: forgets its own cached memberships and ends its own
//                                     subscriptions (each copy holds different connections)
@Configuration
@ConditionalOnProperty(name = "circleup.events.enabled", havingValue = "true", matchIfMissing = true)
public class ValkeyStreamsConfiguration {

    private static final Logger log = LoggerFactory.getLogger(ValkeyStreamsConfiguration.class);

    @Bean(destroyMethod = "stop")
    public StreamMessageListenerContainer<String, MapRecord<String, String, String>> valkeyStreams(
            RedisConnectionFactory connectionFactory,
            RealtimeStreamListener realtimeEvents,
            GroupAccessListener groupEvents) {

        StreamMessageListenerContainerOptions<String, MapRecord<String, String, String>> options =
                StreamMessageListenerContainerOptions.builder()
                        //Wait up to 1 second for new messages in each read
                        .pollTimeout(Duration.ofSeconds(1))
                        .build();
        StreamMessageListenerContainer<String, MapRecord<String, String, String>> container =
                StreamMessageListenerContainer.create(connectionFactory, options);

        container.register(fromNowOn(RealtimeStreamListener.STREAM), realtimeEvents);
        container.register(fromNowOn(GroupAccessListener.STREAM), groupEvents);
        container.start();
        return container;
    }

    //lastConsumed without a consumer group: start at "$" (only messages added from now on),
    //then continue after the last message this copy has read, so none are skipped between reads
    private static StreamReadRequest<String> fromNowOn(String stream) {
        return StreamReadRequest.builder(StreamOffset.create(stream, ReadOffset.lastConsumed()))
                //Keep reading after an error, for example while Valkey restarts. The WebSockets stay open meanwhile.
                .cancelOnError(error -> false)
                .errorHandler(ValkeyStreamsConfiguration::waitBeforeRetrying)
                .build();
    }

    //Runs on the reading thread. Waiting here stops it from retrying hundreds of times a second while Valkey is down.
    private static void waitBeforeRetrying(Throwable error) {
        log.warn("Could not read from Valkey, trying again in 5 seconds: {}", error.getMessage());
        try {
            Thread.sleep(5_000);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
