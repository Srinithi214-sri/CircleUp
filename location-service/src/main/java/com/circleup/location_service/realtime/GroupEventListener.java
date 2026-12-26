package com.circleup.location_service.realtime;

import java.time.Instant;
import java.util.Map;
import java.util.UUID;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.redis.connection.stream.MapRecord;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.stream.StreamListener;
import org.springframework.stereotype.Component;

import com.circleup.location_service.service.LiveLocationService;
import com.circleup.location_service.service.LocationPinService;

/**
 * Reads group-service's events (its GroupEventPublisher is the contract):
 *
 * <pre>
 * type = MEMBER_REMOVED, groupId, userId   someone left or was removed
 * </pre>
 *
 * A removed member's live sharing in that group ends (LOCATION_SHARING_STOPPED is published, so the
 * other members' maps drop the marker) and their pins in that group are deleted. Other groups are
 * not touched. The event's time is its stream id, so a session or pin created after the removal
 * (the user rejoined) is kept: repeated or replayed events are harmless.
 */
@Component
public class GroupEventListener implements StreamListener<String, MapRecord<String, String, String>> {

    public static final String STREAM = "circleup:group-events";

    // This service's own consumer group: it gets every message, and carries on after a restart
    public static final String CONSUMER_GROUP = "location-service";

    private static final Logger log = LoggerFactory.getLogger(GroupEventListener.class);

    private final LiveLocationService liveLocationService;
    private final LocationPinService locationPinService;
    private final StringRedisTemplate redis;

    public GroupEventListener(LiveLocationService liveLocationService, LocationPinService locationPinService,
                              StringRedisTemplate redis) {
        this.liveLocationService = liveLocationService;
        this.locationPinService = locationPinService;
        this.redis = redis;
    }

    @Override
    public void onMessage(MapRecord<String, String, String> message) {
        Map<String, String> fields = message.getValue();
        try {
            if ("MEMBER_REMOVED".equals(fields.get("type"))) {
                UUID groupId = UUID.fromString(fields.get("groupId"));
                UUID userId = UUID.fromString(fields.get("userId"));
                Instant removedAt = Instant.ofEpochMilli(message.getId().getTimestamp());

                boolean sharingEnded = liveLocationService.endSharingOfRemovedMember(groupId, userId, removedAt);
                int pinsDeleted = locationPinService.removePinsOfRemovedMember(groupId, userId, removedAt);
                if (sharingEnded || pinsDeleted > 0) {
                    log.info("Member {} left group {}: sharing ended={}, pins deleted={}",
                            userId, groupId, sharingEnded, pinsDeleted);
                }
            }
            // Any other type is not for this service
        } catch (IllegalArgumentException | NullPointerException e) {
            // A broken message won't get better by trying again, so it is acknowledged below
            log.error("Skipping a group event that cannot be read: {}", fields, e);
        }

        // A Valkey failure above throws before this line: the message then stays on the pending list
        redis.opsForStream().acknowledge(CONSUMER_GROUP, message);
    }
}
