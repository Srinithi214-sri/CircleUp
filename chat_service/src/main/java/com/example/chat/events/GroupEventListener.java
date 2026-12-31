package com.example.chat.events;

import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.UUID;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.redis.connection.stream.MapRecord;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.stream.StreamListener;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.stereotype.Component;

import com.example.chat.cache.ChatCacheService;
import com.example.chat.message.ChatMessageService;
import com.example.chat.websocket.WebSocketSessionRegistry;

/**
 * Listens to group-service's Valkey stream (circleup:group-events) to evict caches
 * and immediately revoke live WebSocket subscriptions when members are removed or groups deleted.
 * It also writes the small lines in the chat: who joined, left or was removed, and calls starting and ending
 * (CALL_STARTED and CALL_ENDED come from call-service), and marks an expense's chat card as deleted
 * (EXPENSE_DELETED comes from expense-service).
 */
@Component
public class GroupEventListener implements StreamListener<String, MapRecord<String, String, String>> {

    public static final String STREAM = "circleup:group-events";
    public static final String CONSUMER_GROUP = "chat-service";

    private static final Logger log = LoggerFactory.getLogger(GroupEventListener.class);

    private final ChatCacheService cache;
    private final WebSocketSessionRegistry sessionRegistry;
    private final StringRedisTemplate redis;
    private final ChatMessageService messages;
    private final SimpMessagingTemplate messagingTemplate;

    public GroupEventListener(ChatCacheService cache,
                              WebSocketSessionRegistry sessionRegistry,
                              StringRedisTemplate redis,
                              ChatMessageService messages,
                              SimpMessagingTemplate messagingTemplate) {
        this.cache = cache;
        this.sessionRegistry = sessionRegistry;
        this.redis = redis;
        this.messages = messages;
        this.messagingTemplate = messagingTemplate;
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
        markExpenseDeleted(fields);
        writeLine(message);

        try {
            redis.opsForStream().acknowledge(CONSUMER_GROUP, message);
        } catch (RuntimeException exception) {
            log.warn("Could not acknowledge group event {}: {}", message.getId(), exception.getMessage());
        }
    }

    /** EXPENSE_DELETED: the expense's card stays in the chat, now saying it was deleted, and updates live. */
    private void markExpenseDeleted(Map<String, String> fields) {
        if (!"EXPENSE_DELETED".equals(fields.get("type"))) {
            return;
        }
        try {
            UUID groupId = UUID.fromString(fields.get("groupId"));
            UUID expenseId = UUID.fromString(fields.get("expenseId"));
            // Same id as the card already shown, so open chats replace it in place
            messages.markExpenseDeleted(groupId, expenseId)
                    .ifPresent(updated -> messagingTemplate.convertAndSend("/topic/groups/" + groupId, updated));
        } catch (RuntimeException exception) {
            log.error("Could not mark the chat card of deleted expense {}", fields, exception);
        }
    }

    /** Saves the event's line in the chat and shows it to everyone who has the chat open. */
    private void writeLine(MapRecord<String, String, String> message) {
        Map<String, String> fields = message.getValue();
        String name = fields.get("name");
        String line = lineFor(fields, name);
        if (line == null) {
            return;
        }
        try {
            UUID groupId = UUID.fromString(fields.get("groupId"));
            UUID userId = UUID.fromString(fields.get("userId"));
            // The same event always gives the same id, so an event read twice is written once
            UUID sourceEventId = UUID.nameUUIDFromBytes(message.getId().getValue().getBytes(StandardCharsets.UTF_8));
            messages.recordSystemLine(groupId, userId, name, line, sourceEventId)
                    .ifPresent(saved -> messagingTemplate.convertAndSend("/topic/groups/" + groupId, saved));
        } catch (RuntimeException exception) {
            log.error("Could not write the chat line for group event {}", fields, exception);
        }
    }

    /** Null when the event has no line. Events from before names were sent have none either. */
    private static String lineFor(Map<String, String> fields, String name) {
        if (name == null || name.isBlank()) {
            return null;
        }
        String removedBy = fields.get("removedBy");
        return switch (String.valueOf(fields.get("type"))) {
            case "MEMBER_ADDED" -> name + " joined the circle";
            case "MEMBER_REMOVED" -> removedBy == null || removedBy.isBlank()
                    ? name + " left the circle"
                    : removedBy + " removed " + name;
            case "CALL_STARTED" -> name + " started a call";
            case "CALL_ENDED" -> "Call ended";
            default -> null;
        };
    }
}
