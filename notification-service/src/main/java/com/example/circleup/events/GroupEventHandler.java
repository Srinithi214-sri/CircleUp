package com.example.circleup.events;

import java.time.Duration;
import java.time.Instant;
import java.util.Arrays;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import com.example.circleup.repository.HandledEvents;
import com.example.circleup.service.NotificationService;

//Decides, for this service only, what to do about one of group-service's events.
//What the messages look like is up to group-service (see its GroupEventPublisher).
//
//Everything for one event happens in one transaction, together with the note that it was handled. So when
//something fails, nothing is saved and it can safely be tried again; and once it worked, a repeat is skipped.
@Component
public class GroupEventHandler {

    //Non-user sender id so event creators who RSVP'd YES also receive their own event reminder.
    private static final UUID REMINDER_SENDER_ID = UUID.fromString("00000000-0000-0000-0000-000000000000");

    //A call that started longer ago than this has stopped ringing in the open pages too
    static final Duration CALL_RINGS_FOR = Duration.ofSeconds(45);

    private static final Logger log = LoggerFactory.getLogger(GroupEventHandler.class);

    private final NotificationService notificationService;
    private final GroupChangeNotifier groupChangeNotifier;
    private final HandledEvents handledEvents;

    public GroupEventHandler(NotificationService notificationService, GroupChangeNotifier groupChangeNotifier,
            HandledEvents handledEvents) {
        this.notificationService = notificationService;
        this.groupChangeNotifier = groupChangeNotifier;
        this.handledEvents = handledEvents;
    }

    //key: the same for every copy of the same event. publishedAt: when it was put on the stream.
    @Transactional
    public void handle(String key, Instant publishedAt, Map<String, String> fields) {
        if (!handledEvents.addIfNew(key)) {
            log.info("Group event {} was already handled, skipping the repeat", key);
            return;
        }
        String type = fields.get("type");
        if ("CALL_STARTED".equals(type) && publishedAt.plus(CALL_RINGS_FOR).isBefore(Instant.now())) {
            log.info("Not ringing for a call that started at {}", publishedAt);
            return;
        }
        if ("GROUP_DELETED".equals(type)) {
            UUID groupId = UUID.fromString(fields.get("groupId"));
            int deleted = notificationService.deleteForGroup(groupId);
            log.info("Group {} was deleted: removed {} notifications", groupId, deleted);
        } else if ("EVENT_REMINDER".equals(type)) {
            handleEventReminder(fields);
        }
        //After the delete above, or "Asha deleted Trip" would be deleted with the rest
        groupChangeNotifier.onEvent(fields);
    }

    private void handleEventReminder(Map<String, String> fields) {
        String rawUsers = fields.get("userIds");
        String text = fields.get("message");
        if (rawUsers == null || rawUsers.isBlank() || text == null || text.isBlank()) {
            return;
        }
        UUID groupId = UUID.fromString(fields.get("groupId"));
        UUID eventId = fields.get("eventId") == null || fields.get("eventId").isBlank()
                ? null : UUID.fromString(fields.get("eventId"));
        Set<UUID> recipients = Arrays.stream(rawUsers.split(","))
                .map(String::trim)
                .filter(id -> !id.isEmpty())
                .map(UUID::fromString)
                .collect(Collectors.toSet());
        if (recipients.isEmpty()) {
            return;
        }
        String trimmed = text.length() > 500 ? text.substring(0, 499) + "…" : text;
        notificationService.notifyUsers(recipients, groupId, REMINDER_SENDER_ID, "EVENT", eventId, id -> trimmed);
    }
}
