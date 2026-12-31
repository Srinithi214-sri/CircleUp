package com.example.service;

import com.example.entity.Event;
import com.example.entity.EventScheduledJob;
import com.example.entity.EventStatus;
import com.example.repository.EventScheduledJobRepository;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Durable DB-backed scheduler queue for event reminders.
 * Uses deterministic idempotency keys, FOR UPDATE SKIP LOCKED claiming, lease expiry recovery
 * after restarts, and exponential retry backoff.
 */
@Service
public class EventReminderJobService {
    private static final Duration BACKOFF_CAP = Duration.ofMinutes(30);
    private static final Duration CATCH_UP_GRACE = Duration.ofMinutes(15);

    private final EventScheduledJobRepository jobRepository;
    private final ObjectMapper objectMapper;
    private final Clock clock;
    private final int maxAttempts;
    private final Duration leaseDuration;

    @Autowired
    public EventReminderJobService(EventScheduledJobRepository jobRepository,
                                   Clock clock,
                                   @Value("${event.scheduler.max-attempts:5}") int maxAttempts,
                                   @Value("${event.scheduler.lease-duration:2m}") Duration leaseDuration) {
        this.jobRepository = jobRepository;
        this.objectMapper = new ObjectMapper();
        this.clock = clock;
        this.maxAttempts = Math.max(1, maxAttempts);
        this.leaseDuration = leaseDuration;
    }

    public EventReminderJobService(EventScheduledJobRepository jobRepository, Clock clock) {
        this(jobRepository, clock, 5, Duration.ofMinutes(2));
    }

    /** Enqueues reminder jobs idempotently for every configured offset of a SCHEDULED event. */
    @Transactional
    public int scheduleReminders(Event event) {
        if (event == null || event.getStatus() != EventStatus.SCHEDULED) {
            return 0;
        }
        Instant now = clock.instant();
        int created = 0;
        for (int minutesBefore : event.reminderOffsetsList()) {
            Instant runAt = event.getStartDateTime().minus(Duration.ofMinutes(minutesBefore));
            // Skip reminders already well in the past; keep ones inside the brief restart catch-up window.
            if (runAt.isBefore(now.minus(CATCH_UP_GRACE)) || !runAt.isBefore(event.getStartDateTime())) {
                continue;
            }
            if (runAt.isBefore(now)) {
                runAt = now;
            }
            String idempotencyKey = idempotencyKey(event.getEventId(), minutesBefore, event.getStartDateTime());
            if (jobRepository.findByIdempotencyKey(idempotencyKey).isPresent()) {
                continue;
            }
            String payload = buildPayloadJson(event, minutesBefore);
            jobRepository.save(EventScheduledJob.reminder(
                    event.getEventId(), event.getGroupId(), minutesBefore, runAt, idempotencyKey, payload, maxAttempts));
            created++;
        }
        return created;
    }

    /** Cancels pending/running reminder jobs when an event is rescheduled, cancelled, or deleted. */
    @Transactional
    public int cancelPendingReminders(UUID eventId) {
        return jobRepository.cancelPendingForEvent(eventId, clock.instant());
    }

    /** Atomically claims a batch of due jobs and recovers stale RUNNING leases left by crashed nodes. */
    @Transactional
    public List<EventScheduledJob> claimDueJobs(int batchSize, String workerId) {
        Instant now = clock.instant();
        Instant lockedUntil = now.plus(leaseDuration);
        List<EventScheduledJob> claimed = jobRepository.claimDueJobsForUpdate(now, Math.max(1, batchSize));
        for (EventScheduledJob job : claimed) {
            job.markRunning(workerId, lockedUntil, now);
        }
        return claimed.isEmpty() ? List.of() : jobRepository.saveAllAndFlush(claimed);
    }

    @Transactional
    public void markSent(UUID jobId) {
        jobRepository.findById(jobId).ifPresent(job -> {
            job.markSent(clock.instant());
            jobRepository.save(job);
        });
    }

    @Transactional
    public void markCancelled(UUID jobId) {
        jobRepository.findById(jobId).ifPresent(job -> {
            job.markCancelled(clock.instant());
            jobRepository.save(job);
        });
    }

    @Transactional
    public void markFailure(UUID jobId, String errorMessage) {
        Instant now = clock.instant();
        jobRepository.findById(jobId).ifPresent(job -> {
            Duration backoff = computeBackoff(job.getAttempts());
            job.markRetryOrFailed(errorMessage, now.plus(backoff), now);
            jobRepository.save(job);
        });
    }

    public static String idempotencyKey(UUID eventId, int minutesBefore, Instant startDateTime) {
        return "REMINDER:" + eventId + ":" + minutesBefore + ":" + startDateTime.getEpochSecond();
    }

    public static Duration computeBackoff(int attempts) {
        long seconds = Math.min(BACKOFF_CAP.toSeconds(), 30L * (1L << Math.min(Math.max(0, attempts - 1), 6)));
        return Duration.ofSeconds(seconds);
    }

    private String buildPayloadJson(Event event, int minutesBefore) {
        String whenLocal = EventTimeZoneSupport.formatInZone(event.getStartDateTime(), event.getTimeZone());
        String offsetLabel = EventTimeZoneSupport.humanOffset(minutesBefore);
        String message = "Reminder: " + event.getTitle().strip() + " starts in " + offsetLabel
                + " at " + event.getLocation().strip() + " (" + whenLocal + ")";

        Map<String, Object> body = new LinkedHashMap<>();
        body.put("eventId", event.getEventId().toString());
        body.put("groupId", event.getGroupId().toString());
        body.put("title", event.getTitle());
        body.put("location", event.getLocation());
        body.put("startDateTime", event.getStartDateTime().toString());
        body.put("timeZone", event.getTimeZone());
        body.put("minutesBefore", minutesBefore);
        body.put("message", message);
        try {
            return objectMapper.writeValueAsString(body);
        } catch (JsonProcessingException exception) {
            throw new IllegalStateException("Could not serialize reminder payload", exception);
        }
    }
}
