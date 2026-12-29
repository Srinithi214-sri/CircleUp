package com.example.circleup.events;

import java.util.Map;
import java.util.UUID;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.redis.connection.stream.MapRecord;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.stream.StreamListener;
import org.springframework.stereotype.Component;

import com.example.circleup.service.NotificationService;

//Reads group-service's events from Valkey and decides, for this service only, what to do about them.
//What the messages look like is up to group-service (see its GroupEventPublisher).
@Component
public class GroupEventListener implements StreamListener<String, MapRecord<String, String, String>> {

    public static final String STREAM = "circleup:group-events";

    //A consumer group: Valkey remembers which messages this service has already handled, so after a restart
    //it carries on where it stopped. Other services use their own group name and get every message too.
    public static final String CONSUMER_GROUP = "notification-service";

    private static final Logger log = LoggerFactory.getLogger(GroupEventListener.class);

    private final NotificationService notificationService;
    private final GroupChangeNotifier groupChangeNotifier;
    private final StringRedisTemplate redis;

    public GroupEventListener(NotificationService notificationService, GroupChangeNotifier groupChangeNotifier,
            StringRedisTemplate redis) {
        this.notificationService = notificationService;
        this.groupChangeNotifier = groupChangeNotifier;
        this.redis = redis;
    }

    @Override
    public void onMessage(MapRecord<String, String, String> message) {
        Map<String, String> fields = message.getValue();
        try {
            if ("GROUP_DELETED".equals(fields.get("type"))) {
                UUID groupId = UUID.fromString(fields.get("groupId"));
                int deleted = notificationService.deleteForGroup(groupId);
                log.info("Group {} was deleted: removed {} notifications", groupId, deleted);
            }
            //After the delete above, or "Asha deleted Trip" would be deleted with the rest
            groupChangeNotifier.onEvent(fields);
        } catch (IllegalArgumentException | NullPointerException e) {
            //A broken message will not get better by trying again, so it is marked as handled below
            log.error("Skipping a group event that cannot be read: {}", fields, e);
        }

        //"Done with this one". A message that is never acknowledged stays on Valkey's pending list.
        redis.opsForStream().acknowledge(CONSUMER_GROUP, message);
    }
}
