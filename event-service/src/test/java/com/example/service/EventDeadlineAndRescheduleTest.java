package com.example.service;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.example.cache.EventCache;
import com.example.dto.CreateEventRequest;
import com.example.dto.UpdateEventRequest;
import com.example.entity.Event;
import com.example.entity.RecurrenceRule;
import com.example.entity.RsvpStatus;
import com.example.exception.InvalidEventDateException;
import com.example.exception.RsvpDeadlinePassedException;
import com.example.repository.EventRSVPRepository;
import com.example.repository.EventRepository;
import com.example.security.CurrentUserProvider;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

class EventDeadlineAndRescheduleTest {

    @Test
    void rejectsRsvpAfterDeadline() {
        EventService eventService = mock(EventService.class);
        EventRSVPRepository rsvpRepo = mock(EventRSVPRepository.class);
        GroupMembershipVerifier verifier = mock(GroupMembershipVerifier.class);
        CurrentUserProvider user = mock(CurrentUserProvider.class);
        EventCache cache = mock(EventCache.class);

        UUID eventId = UUID.randomUUID();
        Event event = Event.create(
                UUID.randomUUID(), UUID.randomUUID(), "Dinner", null, "Bistro",
                Instant.now().plus(Duration.ofHours(2)),
                Instant.now().plus(Duration.ofHours(4)),
                "UTC",
                Instant.now().minus(Duration.ofMinutes(5)), // deadline already passed
                RecurrenceRule.NONE, null, List.of(60));
        ReflectionTestUtils.setField(event, "eventId", eventId);

        when(eventService.requireEventForReadLock(eventId)).thenReturn(event);

        EventRSVPService rsvpService = new EventRSVPService(eventService, rsvpRepo, verifier, user, cache);
        assertThrows(RsvpDeadlinePassedException.class, () -> rsvpService.submit(eventId, RsvpStatus.YES));
    }

    @Test
    void rejectsDeadlineAfterEventStart() {
        EventService service = new EventService(
                mock(EventRepository.class), mock(EventRSVPRepository.class), mock(CurrentUserProvider.class),
                mock(GroupMembershipVerifier.class), mock(EventCache.class), mock(EventNotifier.class));

        CreateEventRequest req = new CreateEventRequest();
        req.setTitle("Trip");
        req.setLocation("Goa");
        req.setStartDateTime(Instant.now().plus(Duration.ofDays(2)));
        req.setEndDateTime(Instant.now().plus(Duration.ofDays(3)));
        req.setRsvpDeadline(Instant.now().plus(Duration.ofDays(2)).plusSeconds(60));

        assertThrows(InvalidEventDateException.class, () -> service.createEvent(UUID.randomUUID(), req));
    }

    @Test
    void rescheduleCancelsOldRemindersSchedulesNewAndNotifiesAttendees() {
        EventRepository eventRepo = mock(EventRepository.class);
        EventRSVPRepository rsvpRepo = mock(EventRSVPRepository.class);
        CurrentUserProvider user = mock(CurrentUserProvider.class);
        GroupMembershipVerifier verifier = mock(GroupMembershipVerifier.class);
        EventCache cache = mock(EventCache.class);
        EventNotifier notifier = mock(EventNotifier.class);
        EventReminderJobService reminderJobs = mock(EventReminderJobService.class);

        UUID groupId = UUID.randomUUID();
        UUID creatorId = UUID.randomUUID();
        UUID eventId = UUID.randomUUID();
        Instant oldStart = Instant.now().plus(Duration.ofDays(2));
        Instant newStart = Instant.now().plus(Duration.ofDays(4));

        Event event = Event.create(groupId, creatorId, "Cricket", null, "Old Ground",
                oldStart, oldStart.plus(Duration.ofHours(2)),
                "Asia/Kolkata", null, RecurrenceRule.NONE, null, List.of(60));
        ReflectionTestUtils.setField(event, "eventId", eventId);

        when(eventRepo.findByIdForUpdate(eventId)).thenReturn(Optional.of(event));
        when(eventRepo.saveAndFlush(any(Event.class))).thenAnswer(inv -> inv.getArgument(0));
        when(user.currentUserId()).thenReturn(creatorId);
        when(verifier.isMember(groupId, creatorId)).thenReturn(true);

        EventService service = new EventService(
                eventRepo, rsvpRepo, user, verifier, cache, notifier, null, reminderJobs);

        UpdateEventRequest update = new UpdateEventRequest();
        update.setTitle("Cricket");
        update.setLocation("New Stadium");
        update.setStartDateTime(newStart);
        update.setEndDateTime(newStart.plus(Duration.ofHours(2)));
        update.setTimeZone("Asia/Kolkata");

        service.updateEvent(eventId, update);

        verify(reminderJobs).cancelPendingReminders(eventId);
        verify(reminderJobs).scheduleReminders(any(Event.class));
        verify(notifier).eventRescheduledAfterCommit(eq(event), contains("New Stadium"));
    }
}
