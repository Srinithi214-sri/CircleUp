package com.example.events;

import com.example.service.EventService;
import java.util.Map;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.redis.connection.stream.MapRecord;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.stream.StreamListener;
import org.springframework.stereotype.Component;

/**
 * Listens to group-service's circleup:group-events Valkey stream.
 * - GROUP_DELETED: idempotently deletes all events (and cascaded RSVPs) for the group and invalidates caches.
 * - MEMBER_REMOVED: logs/records policy; events created by the removed member remain visible to the group,
 *   while future mutations/reads by the removed member are blocked by live group-membership checks.
 */
@Component
public class GroupEventListener implements StreamListener<String, MapRecord<String, String, String>> {
    public static final String STREAM = "circleup:group-events";
    public static final String CONSUMER_GROUP = "event-service";

    private static final Logger log = LoggerFactory.getLogger(GroupEventListener.class);

    private final EventService eventService;
    private final StringRedisTemplate redis;

    public GroupEventListener(EventService eventService, StringRedisTemplate redis) {
        this.eventService = eventService;
        this.redis = redis;
    }

    @Override
    public void onMessage(MapRecord<String, String, String> message) {
        Map<String, String> fields = message.getValue();
        try {
            String type = fields.get("type");
            if ("GROUP_DELETED".equals(type)) {
                UUID groupId = UUID.fromString(fields.get("groupId"));
                int deleted = eventService.deleteEventsForDeletedGroup(groupId);
                log.info("Group {} deleted: removed {} event(s) and invalidated caches", groupId, deleted);
            } else if ("MEMBER_REMOVED".equals(type)) {
                UUID groupId = UUID.fromString(fields.get("groupId"));
                UUID userId = UUID.fromString(fields.get("userId"));
                log.info("Member {} removed from group {}: existing events preserved; live membership checks revoke future access",
                        userId, groupId);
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
