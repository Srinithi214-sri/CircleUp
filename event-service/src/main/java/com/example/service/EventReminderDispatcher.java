package com.example.service;

import com.example.entity.Event;
import com.example.entity.EventReminderDelivery;
import com.example.entity.EventRsvp;
import com.example.entity.EventScheduledJob;
import com.example.entity.EventStatus;
import com.example.entity.RsvpStatus;
import com.example.repository.EventRSVPRepository;
import com.example.repository.EventReminderDeliveryRepository;
import com.example.repository.EventRepository;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Clock;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.data.redis.connection.stream.RecordId;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Polls durable event_scheduled_jobs (claimed via PostgreSQL FOR UPDATE SKIP LOCKED),
 * resolves the CURRENT list of YES RSVPs at send time, and delivers one EVENT_REMINDER
 * per YES user through Valkey's circleup:realtime-events stream.
 *
 * <p>Per-user delivery status rows in event_reminder_deliveries ensure retries never
 * re-send to users who already received the reminder.
 */
@Component
@ConditionalOnProperty(name = "event.scheduler.enabled", havingValue = "true", matchIfMissing = true)
public class EventReminderDispatcher {
    public static final String REALTIME_STREAM = "circleup:realtime-events";
    public static final String GROUP_EVENTS_STREAM = "circleup:group-events";
    private static final Logger log = LoggerFactory.getLogger(EventReminderDispatcher.class);

    private final EventReminderJobService jobService;
    private final EventRepository eventRepository;
    private final EventRSVPRepository rsvpRepository;
    private final EventReminderDeliveryRepository deliveryRepository;
    private final StringRedisTemplate redis;
    private final ObjectMapper objectMapper;
    private final Clock clock;
    private final int batchSize;
    private final String workerId;

    @Autowired
    public EventReminderDispatcher(EventReminderJobService jobService,
                                   EventRepository eventRepository,
                                   EventRSVPRepository rsvpRepository,
                                   EventReminderDeliveryRepository deliveryRepository,
                                   @Autowired(required = false) StringRedisTemplate redis,
                                   Clock clock,
                                   @Value("${event.scheduler.batch-size:20}") int batchSize) {
        this.jobService = jobService;
        this.eventRepository = eventRepository;
        this.rsvpRepository = rsvpRepository;
        this.deliveryRepository = deliveryRepository;
        this.redis = redis;
        this.objectMapper = new ObjectMapper();
        this.clock = clock;
        this.batchSize = Math.max(1, batchSize);
        this.workerId = "event-svc-" + UUID.randomUUID().toString().substring(0, 8);
    }

    @Scheduled(fixedDelayString = "${event.scheduler.poll-interval-ms:15000}")
    public int dispatchDueJobs() {
        List<EventScheduledJob> jobs = jobService.claimDueJobs(batchSize, workerId);
        int sentJobs = 0;
        for (EventScheduledJob job : jobs) {
            if (processSingle(job)) {
                sentJobs++;
            }
        }
        return sentJobs;
    }

    boolean processSingle(EventScheduledJob job) {
        Optional<Event> found = eventRepository.findById(job.getEventId());
        if (found.isEmpty() || found.get().getStatus() != EventStatus.SCHEDULED) {
            jobService.markCancelled(job.getJobId());
            return false;
        }
        Event event = found.get();
        Instant now = clock.instant();
        if (!event.getEndDateTime().isAfter(now)) {
            jobService.markCancelled(job.getJobId());
            return false;
        }

        // Read CURRENT YES RSVPs at send time so late YES votes are included and changed NO/MAYBE votes excluded.
        Set<UUID> yesUserIds = new LinkedHashSet<>();
        for (EventRsvp rsvp : rsvpRepository.findAllByEvent_EventIdOrderByCreatedAtAsc(event.getEventId())) {
            if (rsvp.getStatus() == RsvpStatus.YES) {
                yesUserIds.add(rsvp.getUserId());
            }
        }
        if (yesUserIds.isEmpty()) {
            jobService.markSent(job.getJobId());
            return true;
        }
        if (redis == null) {
            jobService.markFailure(job.getJobId(), "Valkey is not configured");
            return false;
        }

        String payloadJson = buildFreshPayload(event, job.getMinutesBefore());
        String reminderMessage = buildReminderMessage(event, job.getMinutesBefore());
        List<UUID> deliveredUserIds = new java.util.ArrayList<>();
        int failures = 0;
        String lastError = null;

        for (UUID userId : yesUserIds) {
            EventReminderDelivery delivery = deliveryRepository
                    .findByJobIdAndUserId(job.getJobId(), userId)
                    .orElseGet(() -> deliveryRepository.save(
                            EventReminderDelivery.pending(job.getJobId(), event.getEventId(), userId)));
            if (delivery.isSent()) {
                // Already delivered in an earlier attempt: never send twice.
                continue;
            }
            try {
                RecordId recordId = redis.opsForStream().add(REALTIME_STREAM, Map.of(
                        "type", "EVENT_REMINDER",
                        "target", "user:" + userId,
                        "payload", payloadJson));
                if (recordId == null) {
                    throw new IllegalStateException("Valkey returned null stream record id");
                }
                delivery.markSent(clock.instant());
                deliveryRepository.save(delivery);
                deliveredUserIds.add(userId);
            } catch (RuntimeException exception) {
                failures++;
                lastError = exception.getMessage() != null
                        ? exception.getMessage()
                        : exception.getClass().getSimpleName();
                delivery.markFailed(lastError, clock.instant());
                deliveryRepository.save(delivery);
                log.warn("Failed reminder delivery for job {} event {} user {}: {}",
                        job.getJobId(), event.getEventId(), userId, exception.getClass().getSimpleName());
            }
        }

        // Persist one durable notification per newly delivered YES user via notification-service's
        // consumer group (survives refresh/offline and triggers Web Push).
        if (!deliveredUserIds.isEmpty()) {
            try {
                String userIdsCsv = deliveredUserIds.stream()
                        .map(UUID::toString)
                        .collect(java.util.stream.Collectors.joining(","));
                redis.opsForStream().add(GROUP_EVENTS_STREAM, Map.of(
                        "type", "EVENT_REMINDER",
                        "groupId", event.getGroupId().toString(),
                        "eventId", event.getEventId().toString(),
                        "userIds", userIdsCsv,
                        "message", reminderMessage));
            } catch (RuntimeException exception) {
                log.warn("Could not publish durable EVENT_REMINDER to {} for event {}: {}",
                        GROUP_EVENTS_STREAM, event.getEventId(), exception.getClass().getSimpleName());
            }
        }

        if (failures > 0) {
            jobService.markFailure(job.getJobId(), failures + " reminder delivery failure(s): " + lastError);
            return false;
        }
        // Broadcast to the circle topic only when the final (nearest) reminder fires so
        // open event cards unlock "Start call" right at the call-window reminder (not 24h early).
        int unlockOffset = event.reminderOffsetsList().stream().mapToInt(Integer::intValue).min()
                .orElse(job.getMinutesBefore());
        if (job.getMinutesBefore() <= unlockOffset) {
            try {
                redis.opsForStream().add(REALTIME_STREAM, Map.of(
                        "type", "EVENT_REMINDER",
                        "target", "group:" + event.getGroupId(),
                        "payload", payloadJson));
            } catch (RuntimeException exception) {
                log.warn("Could not broadcast group EVENT_REMINDER for event {}: {}",
                        event.getEventId(), exception.getClass().getSimpleName());
            }
        }
        jobService.markSent(job.getJobId());
        return true;
    }

    private String buildReminderMessage(Event event, int minutesBefore) {
        String whenLocal = EventTimeZoneSupport.formatInZone(event.getStartDateTime(), event.getTimeZone());
        String offsetLabel = EventTimeZoneSupport.humanOffset(minutesBefore);
        return "Reminder: " + event.getTitle().strip() + " starts in " + offsetLabel
                + " at " + event.getLocation().strip() + " (" + whenLocal + ")";
    }

    private String buildFreshPayload(Event event, int minutesBefore) {
        String message = buildReminderMessage(event, minutesBefore);

        Map<String, Object> body = new LinkedHashMap<>();
        body.put("eventId", event.getEventId().toString());
        body.put("groupId", event.getGroupId().toString());
        body.put("title", event.getTitle());
        body.put("location", event.getLocation());
        body.put("startDateTime", event.getStartDateTime().toString());
        body.put("timeZone", event.getTimeZone());
        body.put("minutesBefore", minutesBefore);
        body.put("message", message);
        body.put("createdAt", clock.instant().toString());
        try {
            return objectMapper.writeValueAsString(body);
        } catch (JsonProcessingException exception) {
            throw new IllegalStateException("Could not serialize reminder payload", exception);
        }
    }
}
