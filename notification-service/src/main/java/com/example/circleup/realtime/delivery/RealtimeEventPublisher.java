package com.example.circleup.realtime.delivery;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.redis.connection.RedisStreamCommands.XAddOptions;
import org.springframework.data.redis.connection.stream.MapRecord;
import org.springframework.data.redis.connection.stream.StreamRecords;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

import jakarta.annotation.PreDestroy;
import tools.jackson.databind.json.JsonMapper;

//Lets the notification side push a live update to a user's browser, e.g. "you have a new notification".
//
//Why go through Valkey instead of handing it straight to RealtimeDelivery in this same app?
//With several copies of this service running, the user's browser may be connected to a different copy
//than the one that saved the notification. Adding it to circleup:realtime-events lets EVERY copy see it,
//and the one holding the user's connection delivers it. It is the same contract the other services use.
@Component
public class RealtimeEventPublisher {

    private static final Logger log = LoggerFactory.getLogger(RealtimeEventPublisher.class);

    //Keep about the newest 10,000 messages, so Valkey does not fill up (the same as group-service's EventBus).
    //Nobody needs the old ones: they are read as they arrive and never replayed.
    private static final XAddOptions KEEP_NEWEST = XAddOptions.maxlen(10_000).approximateTrimming(true);

    private final StringRedisTemplate redis;
    private final JsonMapper jsonMapper;

    //Publishing happens in the background, so whoever triggered it never waits for Valkey.
    //This matters: expense-service gives its gRPC call 2 seconds, and while Valkey is down every write
    //would wait for its own 2-second timeout. The notification is already saved by then, and the
    //browser still sees it on its next GET /notifications, so a lost live update does little harm.
    //Virtual threads: cheap enough to start one per message.
    private final ExecutorService background = Executors.newVirtualThreadPerTaskExecutor();

    public RealtimeEventPublisher(StringRedisTemplate redis, JsonMapper jsonMapper) {
        this.redis = redis;
        this.jsonMapper = jsonMapper;
    }

    //Delivered to the user's /user/queue/updates as {"type": type, "payload": payload}
    public void publishToUser(UUID userId, String type, Object payload) {
        MapRecord<String, String, String> record = toRecord(userId, type, payload);
        background.execute(() -> {
            try {
                redis.opsForStream().add(record, KEEP_NEWEST);
            } catch (RuntimeException e) {
                log.warn("Could not publish {} for user {} to Valkey; they will see it on their next refresh: {}",
                        type, userId, e.getMessage());
            }
        });
    }

    //The entry exactly as RealtimeStreamListener expects it. Public so a test can check that the two agree.
    public MapRecord<String, String, String> toRecord(UUID userId, String type, Object payload) {
        return StreamRecords.newRecord()
                .in(RealtimeStreamListener.STREAM)
                .ofMap(Map.of(
                        "type", type,
                        "target", "user:" + userId,
                        "payload", jsonMapper.writeValueAsString(payload)));
    }

    @PreDestroy
    void stop() {
        background.close();
    }
}
