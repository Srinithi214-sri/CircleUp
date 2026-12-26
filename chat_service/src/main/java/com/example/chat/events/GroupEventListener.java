package com.example.chat.events;

import java.util.Map;
import java.util.UUID;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.redis.connection.stream.MapRecord;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.stream.StreamListener;
import org.springframework.stereotype.Component;

import com.example.chat.cache.ChatCacheService;
import com.example.chat.websocket.WebSocketSessionRegistry;

/**
 * Listens to group-service's Valkey stream (circleup:group-events) to evict caches
 * and immediately revoke live WebSocket subscriptions when members are removed or groups deleted.
 */
@Component
public class GroupEventListener implements StreamListener<String, MapRecord<String, String, String>> {

    public static final String STREAM = "circleup:group-events";
    public static final String CONSUMER_GROUP = "chat-service";

    private static final Logger log = LoggerFactory.getLogger(GroupEventListener.class);

    private final ChatCacheService cache;
    private final WebSocketSessionRegistry sessionRegistry;
    private final StringRedisTemplate redis;

    public GroupEventListener(ChatCacheService cache,
                              WebSocketSessionRegistry sessionRegistry,
                              StringRedisTemplate redis) {
        this.cache = cache;
        this.sessionRegistry = sessionRegistry;
        this.redis = redis;
    }

    @Override
    public void onMessage(MapRecord<String, String, String> message) {
        Map<String, String> fields = message.getValue();
        try {
            String type = fields.get("type");
            if ("MEMBER_REMOVED".equals(type)) {
                UUID groupId = UUID.fromString(fields.get("groupId"));
                UUID userId = UUID.fromString(fields.get("userId"));
                cache.evictMember(groupId, userId);
                int closed = sessionRegistry.revokeMember(groupId, userId);
                log.info("Member {} removed from group {}: evicted cache and closed {} live session(s)",
                        userId, groupId, closed);
            } else if ("MEMBER_ADDED".equals(type)) {
                UUID groupId = UUID.fromString(fields.get("groupId"));
                UUID userId = UUID.fromString(fields.get("userId"));
                cache.evictMember(groupId, userId);
                log.info("Member {} added to group {}: evicted membership cache", userId, groupId);
            } else if ("GROUP_DELETED".equals(type)) {
                UUID groupId = UUID.fromString(fields.get("groupId"));
                cache.evictGroup(groupId);
                int closed = sessionRegistry.revokeGroup(groupId);
                log.info("Group {} deleted: evicted cache and closed {} live session(s)", groupId, closed);
            }
        } catch (IllegalArgumentException | NullPointerException exception) {
            log.error("Skipping malformed group event: {}", fields, exception);
        }

        try {
            redis.opsForStream().acknowledge(CONSUMER_GROUP, message);
        } catch (RuntimeException exception) {
            log.warn("Could not acknowledge group event {}: {}", message.getId(), exception.getMessage());
        }
    }
}
