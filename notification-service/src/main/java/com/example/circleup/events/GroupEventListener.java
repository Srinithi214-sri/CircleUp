package com.example.circleup.events;

import java.time.Instant;
import java.util.Map;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.redis.connection.stream.MapRecord;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.stream.StreamListener;
import org.springframework.stereotype.Component;

//Reads group-service's events from Valkey and hands each one to GroupEventHandler.
//
//Only when that worked is the message acknowledged ("done with this one"). When it did not, for example because
//the database is down for a moment, the message stays on Valkey's pending list and PendingEvents tries it again.
@Component
public class GroupEventListener implements StreamListener<String, MapRecord<String, String, String>> {

    public static final String STREAM = "circleup:group-events";

    //A consumer group: Valkey remembers which messages this service has already handled, so after a restart
    //it carries on where it stopped. Other services use their own group name and get every message too.
    public static final String CONSUMER_GROUP = "notification-service";

    private static final Logger log = LoggerFactory.getLogger(GroupEventListener.class);

    private final GroupEventHandler handler;
    private final StringRedisTemplate redis;

    public GroupEventListener(GroupEventHandler handler, StringRedisTemplate redis) {
        this.handler = handler;
        this.redis = redis;
    }

    @Override
    public void onMessage(MapRecord<String, String, String> message) {
        Map<String, String> fields = message.getValue();
        try {
            handler.handle(keyOf(message), publishedAt(message), fields);
        } catch (IllegalArgumentException | NullPointerException e) {
            //A broken message will not get better by trying again, so it is marked as handled below
            log.error("Skipping a group event that cannot be read: {}", fields, e);
        } catch (RuntimeException e) {
            log.warn("Could not handle group event {}, trying again later: {}", message.getId(), e.toString());
            return;
        }
        redis.opsForStream().acknowledge(CONSUMER_GROUP, message);
    }

    //group-service gives every event its own messageId, and may send the same event twice.
    //For events without one (from other services), its place in the stream is the next best thing.
    private static String keyOf(MapRecord<String, String, String> message) {
        String messageId = message.getValue().get("messageId");
        return messageId == null || messageId.isBlank() ? message.getId().getValue() : messageId;
    }

    //Valkey's ids start with the time the message was added
    private static Instant publishedAt(MapRecord<String, String, String> message) {
        Long millis = message.getId().getTimestamp();
        return millis == null ? Instant.now() : Instant.ofEpochMilli(millis);
    }
}
