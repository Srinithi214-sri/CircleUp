package com.circleup.call_service;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.redis.connection.RedisStreamCommands.XAddOptions;
import org.springframework.data.redis.connection.stream.StreamRecords;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

import tools.jackson.databind.json.JsonMapper;

// Tells the other services about calls, through Valkey streams.
@Component
public class CallEvents {

    private static final Logger log = LoggerFactory.getLogger(CallEvents.class);
    private static final XAddOptions KEEP_NEWEST = XAddOptions.maxlen(10_000).approximateTrimming(true);

    private final StringRedisTemplate redis;
    private final JsonMapper json;

    public CallEvents(StringRedisTemplate redis, JsonMapper json) {
        this.redis = redis;
        this.json = json;
    }

    /** Sent by notification-service to every page this person has open. */
    public void toUser(UUID userId, String type, Map<String, String> payload) {
        publish("circleup:realtime-events",
                Map.of("type", type, "target", "user:" + userId, "payload", json.writeValueAsString(payload)));
    }

    /** Sent by notification-service to every browser viewing this circle (live event card updates). */
    public void toGroupRealtime(UUID groupId, String type, Map<String, String> payload) {
        publish("circleup:realtime-events",
                Map.of("type", type, "target", "group:" + groupId, "payload", json.writeValueAsString(payload)));
    }

    /**
     * chat-service writes a line in the circle's chat. notification-service sends a pop-up to the members, who
     * may have CircleUp closed. With a callId the pop-up opens that call; a circle's call has a page of its own.
     */
    public void callStarted(CallRecord call, List<UUID> members) {
        Map<String, String> fields = about("CALL_STARTED", call);
        fields.put("members", members.stream().map(UUID::toString).collect(Collectors.joining(",")));
        if (call.getEventId() != null) {
            fields.put("callId", call.getCallId().toString());
        }
        publish("circleup:group-events", fields);
    }

    /** chat-service writes a line in the circle's chat. */
    public void callEnded(CallRecord call) {
        publish("circleup:group-events", about("CALL_ENDED", call));
    }

    private static Map<String, String> about(String type, CallRecord call) {
        return new HashMap<>(Map.of("type", type, "groupId", call.getGroupId().toString(),
                "userId", call.getHostUserId().toString(), "name", call.getHostName()));
    }

    private void publish(String stream, Map<String, String> fields) {
        try {
            redis.opsForStream().add(StreamRecords.string(fields).withStreamKey(stream), KEEP_NEWEST);
        } catch (RuntimeException e) {
            log.error("Could not publish {} to {}", fields.get("type"), stream, e);
        }
    }
}
