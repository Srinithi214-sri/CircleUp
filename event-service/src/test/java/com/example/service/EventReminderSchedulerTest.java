package com.example.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.example.entity.Event;
import com.example.entity.EventReminderDelivery;
import com.example.entity.EventRsvp;
import com.example.entity.EventScheduledJob;
import com.example.entity.EventStatus;
import com.example.entity.JobStatus;
import com.example.entity.RecurrenceRule;
import com.example.entity.RsvpStatus;
import com.example.repository.EventRSVPRepository;
import com.example.repository.EventReminderDeliveryRepository;
import com.example.repository.EventRepository;
import com.example.repository.EventScheduledJobRepository;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.connection.stream.RecordId;
import org.springframework.data.redis.core.StreamOperations;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.test.util.ReflectionTestUtils;

class EventReminderSchedulerTest {
    private static final Instant NOW = Instant.parse("2027-01-10T10:00:00Z");

    @Test
    void schedulesRemindersIdempotentlyAndSkipsAlreadyExistingKeys() {
        EventScheduledJobRepository jobRepo = mock(EventScheduledJobRepository.class);
        EventReminderJobService service = new EventReminderJobService(jobRepo, Clock.fixed(NOW, ZoneOffset.UTC));

        UUID eventId = UUID.randomUUID();
        Event event = Event.create(
                UUID.randomUUID(), UUID.randomUUID(), "Cricket", null, "Ground",
                NOW.plus(Duration.ofHours(26)), NOW.plus(Duration.ofHours(28)),
                "Asia/Kolkata", null, RecurrenceRule.NONE, null, List.of(60, 1440));
        ReflectionTestUtils.setField(event, "eventId", eventId);

        String k60 = EventReminderJobService.idempotencyKey(eventId, 60, event.getStartDateTime());
        String k1440 = EventReminderJobService.idempotencyKey(eventId, 1440, event.getStartDateTime());
        when(jobRepo.findByIdempotencyKey(k60)).thenReturn(Optional.empty());
        when(jobRepo.findByIdempotencyKey(k1440))
                .thenReturn(Optional.of(EventScheduledJob.reminder(eventId, event.getGroupId(), 1440, NOW, k1440, "{}", 5)));

        int created = service.scheduleReminders(event);
        assertEquals(1, created);
        verify(jobRepo, times(1)).save(any(EventScheduledJob.class));
    }

    @Test
    @SuppressWarnings("unchecked")
    void readsLiveYesRsvpsAtSendTimeAndExcludesNoAndMaybe() {
        EventReminderJobService jobService = mock(EventReminderJobService.class);
        EventRepository eventRepo = mock(EventRepository.class);
        EventRSVPRepository rsvpRepo = mock(EventRSVPRepository.class);
        EventReminderDeliveryRepository deliveryRepo = mock(EventReminderDeliveryRepository.class);
        StringRedisTemplate redis = mock(StringRedisTemplate.class);
        StreamOperations<String, Object, Object> streamOps = mock(StreamOperations.class);
        when(redis.opsForStream()).thenReturn(streamOps);

        UUID eventId = UUID.randomUUID();
        UUID groupId = UUID.randomUUID();
        UUID yes1 = UUID.randomUUID();
        UUID yes2 = UUID.randomUUID();
        UUID noUser = UUID.randomUUID();
        UUID maybeUser = UUID.randomUUID();

        Event active = Event.create(groupId, yes1, "Dinner", null, "Cafe",
                NOW.plus(Duration.ofHours(1)), NOW.plus(Duration.ofHours(3)),
                "Asia/Kolkata", null, RecurrenceRule.NONE, null, List.of(60));
        ReflectionTestUtils.setField(active, "eventId", eventId);

        EventScheduledJob due = EventScheduledJob.reminder(eventId, groupId, 60, NOW, "key-1", "{}", 5);
        UUID jobId = UUID.randomUUID();
        ReflectionTestUtils.setField(due, "jobId", jobId);

        when(jobService.claimDueJobs(eq(20), any())).thenReturn(List.of(due));
        when(eventRepo.findById(eventId)).thenReturn(Optional.of(active));
        when(rsvpRepo.findAllByEvent_EventIdOrderByCreatedAtAsc(eventId)).thenReturn(List.of(
                EventRsvp.create(active, yes1, RsvpStatus.YES),
                EventRsvp.create(active, yes2, RsvpStatus.YES),
                EventRsvp.create(active, noUser, RsvpStatus.NO),
                EventRsvp.create(active, maybeUser, RsvpStatus.MAYBE)));
        when(deliveryRepo.findByJobIdAndUserId(any(), any())).thenReturn(Optional.empty());
        when(deliveryRepo.save(any(EventReminderDelivery.class))).thenAnswer(inv -> inv.getArgument(0));
        when(streamOps.add(eq(EventReminderDispatcher.REALTIME_STREAM), anyMap())).thenReturn(RecordId.of("1-0"));

        EventReminderDispatcher dispatcher = new EventReminderDispatcher(
                jobService, eventRepo, rsvpRepo, deliveryRepo, redis, Clock.fixed(NOW, ZoneOffset.UTC), 20);
        assertEquals(1, dispatcher.dispatchDueJobs());

        verify(streamOps).add(eq(EventReminderDispatcher.REALTIME_STREAM),
                argThat((Map<String, String> m) -> ("user:" + yes1).equals(m.get("target"))));
        verify(streamOps).add(eq(EventReminderDispatcher.REALTIME_STREAM),
                argThat((Map<String, String> m) -> ("user:" + yes2).equals(m.get("target"))));
        verify(streamOps).add(eq(EventReminderDispatcher.REALTIME_STREAM),
                argThat((Map<String, String> m) -> ("group:" + groupId).equals(m.get("target"))));
        verify(streamOps).add(eq(EventReminderDispatcher.GROUP_EVENTS_STREAM),
                argThat((Map<String, String> m) -> "EVENT_REMINDER".equals(m.get("type"))
                        && groupId.toString().equals(m.get("groupId"))
                        && eventId.toString().equals(m.get("eventId"))
                        && m.get("userIds").contains(yes1.toString())
                        && m.get("userIds").contains(yes2.toString())
                        && !m.get("userIds").contains(noUser.toString())));
        verify(streamOps, never()).add(eq(EventReminderDispatcher.REALTIME_STREAM),
                argThat((Map<String, String> m) -> ("user:" + noUser).equals(m.get("target"))));
        verify(streamOps, never()).add(eq(EventReminderDispatcher.REALTIME_STREAM),
                argThat((Map<String, String> m) -> ("user:" + maybeUser).equals(m.get("target"))));
        verify(jobService).markSent(jobId);

        // Cancelled event must cancel the job without publishing.
        active.update("Dinner", null, "Cafe", active.getStartDateTime(), active.getEndDateTime(), EventStatus.CANCELLED);
        assertFalse(dispatcher.processSingle(due));
        verify(jobService).markCancelled(jobId);
    }

    @Test
    @SuppressWarnings("unchecked")
    void retrySendsOnlyToFailedRecipientWithoutRepeatingSuccessfulUser() {
        EventReminderJobService jobService = mock(EventReminderJobService.class);
        EventRepository eventRepo = mock(EventRepository.class);
        EventRSVPRepository rsvpRepo = mock(EventRSVPRepository.class);
        EventReminderDeliveryRepository deliveryRepo = mock(EventReminderDeliveryRepository.class);
        StringRedisTemplate redis = mock(StringRedisTemplate.class);
        StreamOperations<String, Object, Object> streamOps = mock(StreamOperations.class);
        when(redis.opsForStream()).thenReturn(streamOps);

        UUID eventId = UUID.randomUUID();
        UUID groupId = UUID.randomUUID();
        UUID userA = UUID.randomUUID();
        UUID userB = UUID.randomUUID();
        Event active = Event.create(groupId, userA, "Match", null, "Stadium",
                NOW.plus(Duration.ofHours(1)), NOW.plus(Duration.ofHours(3)));
        ReflectionTestUtils.setField(active, "eventId", eventId);

        EventScheduledJob due = EventScheduledJob.reminder(eventId, groupId, 60, NOW, "key-partial", "{}", 5);
        UUID jobId = UUID.randomUUID();
        ReflectionTestUtils.setField(due, "jobId", jobId);

        Map<UUID, EventReminderDelivery> store = new HashMap<>();
        when(eventRepo.findById(eventId)).thenReturn(Optional.of(active));
        when(rsvpRepo.findAllByEvent_EventIdOrderByCreatedAtAsc(eventId)).thenReturn(List.of(
                EventRsvp.create(active, userA, RsvpStatus.YES),
                EventRsvp.create(active, userB, RsvpStatus.YES)));
        when(deliveryRepo.findByJobIdAndUserId(eq(jobId), any(UUID.class)))
                .thenAnswer(inv -> Optional.ofNullable(store.get(inv.getArgument(1))));
        when(deliveryRepo.save(any(EventReminderDelivery.class))).thenAnswer(inv -> {
            EventReminderDelivery d = inv.getArgument(0);
            store.put(d.getUserId(), d);
            return d;
        });

        // Attempt 1: userA succeeds, userB fails.
        when(streamOps.add(eq(EventReminderDispatcher.REALTIME_STREAM),
                argThat((Map<String, String> m) -> ("user:" + userA).equals(m.get("target")))))
                .thenReturn(RecordId.of("1-0"));
        when(streamOps.add(eq(EventReminderDispatcher.REALTIME_STREAM),
                argThat((Map<String, String> m) -> ("user:" + userB).equals(m.get("target")))))
                .thenThrow(new RuntimeException("transient failure"))
                .thenReturn(RecordId.of("2-0"));

        EventReminderDispatcher dispatcher = new EventReminderDispatcher(
                jobService, eventRepo, rsvpRepo, deliveryRepo, redis, Clock.fixed(NOW, ZoneOffset.UTC), 20);

        assertFalse(dispatcher.processSingle(due));
        verify(jobService).markFailure(eq(jobId), any());
        assertEquals(EventReminderDelivery.DeliveryStatus.SENT, store.get(userA).getStatus());
        assertEquals(EventReminderDelivery.DeliveryStatus.FAILED, store.get(userB).getStatus());

        // Attempt 2: userA MUST NOT be called again; only userB receives the retry!
        assertTrue(dispatcher.processSingle(due));
        verify(streamOps, times(1)).add(eq(EventReminderDispatcher.REALTIME_STREAM),
                argThat((Map<String, String> m) -> ("user:" + userA).equals(m.get("target"))));
        verify(streamOps, times(2)).add(eq(EventReminderDispatcher.REALTIME_STREAM),
                argThat((Map<String, String> m) -> ("user:" + userB).equals(m.get("target"))));
        verify(jobService).markSent(jobId);
    }

    @Test
    void marksRetryWithBackoffThenFailedAfterMaxAttempts() {
        EventScheduledJob job = EventScheduledJob.reminder(
                UUID.randomUUID(), UUID.randomUUID(), 60, NOW, "key-retry", "{}", 2);
        job.markRunning("w1", NOW.plus(Duration.ofMinutes(2)), NOW);
        job.markRetryOrFailed("Valkey down", NOW.plus(EventReminderJobService.computeBackoff(1)), NOW);
        assertEquals(JobStatus.PENDING, job.getStatus());
        assertEquals(1, job.getAttempts());

        job.markRunning("w2", NOW.plus(Duration.ofMinutes(4)), NOW.plusSeconds(30));
        job.markRetryOrFailed("Still down", NOW.plusSeconds(90), NOW.plusSeconds(30));
        assertEquals(JobStatus.FAILED, job.getStatus());
        assertTrue(job.getLastError().contains("Still down"));
        assertTrue(EventReminderJobService.computeBackoff(3).compareTo(EventReminderJobService.computeBackoff(1)) > 0);
    }
}
