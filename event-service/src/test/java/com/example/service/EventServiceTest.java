package com.example.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.example.cache.EventCache;
import com.example.dto.CreateEventRequest;
import com.example.dto.EventResponse;
import com.example.dto.PageResponse;
import com.example.dto.UpdateEventRequest;
import com.example.entity.Event;
import com.example.entity.EventRsvp;
import com.example.entity.EventStatus;
import com.example.entity.RsvpStatus;
import com.example.exception.EventAlreadyCancelledException;
import com.example.exception.InvalidEventDateException;
import com.example.exception.InvalidEventStateException;
import com.example.exception.UnauthorizedEventOperationException;
import com.example.exception.UserNotGroupMemberException;
import com.example.repository.EventRSVPRepository;
import com.example.repository.EventRepository;
import com.example.security.CurrentUserProvider;
import java.lang.reflect.Field;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;

@ExtendWith(MockitoExtension.class)
class EventServiceTest {
    @Mock EventRepository eventRepository;
    @Mock EventRSVPRepository rsvpRepository;
    @Mock CurrentUserProvider currentUserProvider;
    @Mock EventCache eventCache;
    @Mock GroupMembershipVerifier groupMembershipVerifier;
    @Mock EventNotifier eventNotifier;
    @Mock EventPollPublisher pollPublisher;

    private EventService service;
    private final UUID userId = UUID.randomUUID();
    private final UUID groupId = UUID.randomUUID();

    @BeforeEach
    void setUp() {
        service = new EventService(eventRepository, rsvpRepository, currentUserProvider,
                groupMembershipVerifier, eventCache, eventNotifier, pollPublisher);
        lenient().when(currentUserProvider.currentUserId()).thenReturn(userId);
        lenient().when(currentUserProvider.currentDisplayName()).thenReturn("Alice");
        lenient().when(groupMembershipVerifier.isMember(any(), any())).thenReturn(true);
    }

    @Test
    void createsEventWithAuthenticatedCreatorYesRsvpAndPublishesPoll() {
        Instant start = Instant.now().plus(2, ChronoUnit.DAYS);
        Instant end = start.plus(2, ChronoUnit.HOURS);
        CreateEventRequest request = createRequest(start, end);
        when(eventRepository.saveAndFlush(any(Event.class))).thenAnswer(invocation -> {
            Event e = invocation.getArgument(0);
            setField(e, "eventId", UUID.randomUUID());
            setField(e, "createdAt", Instant.now());
            setField(e, "updatedAt", Instant.now());
            return e;
        });

        EventResponse response = service.createEvent(groupId, request);

        assertEquals(userId, response.createdBy());
        assertEquals(start, response.startDateTime());
        ArgumentCaptor<Event> eventCaptor = ArgumentCaptor.forClass(Event.class);
        verify(eventRepository).saveAndFlush(eventCaptor.capture());
        assertEquals(1, eventCaptor.getValue().getRsvps().size());
        assertEquals(userId, eventCaptor.getValue().getRsvps().getFirst().getUserId());
        assertEquals(RsvpStatus.YES, eventCaptor.getValue().getRsvps().getFirst().getStatus());
        verify(rsvpRepository, never()).save(any());
        verify(eventCache).invalidateGroupEventsAfterCommit(groupId);
        verify(eventNotifier).eventCreatedAfterCommit(any(Event.class));
        verify(pollPublisher).publishCreatedAfterCommit(any());
    }

    @Test
    void cancellingAnEventNotifiesTheCircleOnceAndRejectsSecondUpdate() {
        Event event = scheduledEvent(groupId, userId, Instant.now().plus(1, ChronoUnit.DAYS));
        when(eventRepository.findByIdForUpdate(event.getEventId())).thenReturn(Optional.of(event));
        when(eventRepository.saveAndFlush(event)).thenReturn(event);
        when(rsvpRepository.countByEventIdsAndStatus(List.of(event.getEventId()))).thenReturn(List.of());
        UpdateEventRequest cancel = updateRequest(event.getStartDateTime(), EventStatus.CANCELLED);

        service.updateEvent(event.getEventId(), cancel);
        verify(eventNotifier, times(1)).eventCancelledAfterCommit(event);

        // Updating an already-cancelled event is rejected and sends no second notification
        assertThrows(EventAlreadyCancelledException.class, () -> service.updateEvent(event.getEventId(), cancel));
        verify(eventNotifier, times(1)).eventCancelledAfterCommit(any());
    }

    @Test
    void reschedulingDateNotifiesAndDescriptionOnlyEditDoesNotNotify() {
        Event event = scheduledEvent(groupId, userId, Instant.now().plus(1, ChronoUnit.DAYS));
        when(eventRepository.findByIdForUpdate(event.getEventId())).thenReturn(Optional.of(event));
        when(eventRepository.saveAndFlush(event)).thenReturn(event);
        when(rsvpRepository.countByEventIdsAndStatus(List.of(event.getEventId()))).thenReturn(List.of());

        // Same start/end/location -> description/title-only edit does not notify.
        UpdateEventRequest descOnly = updateRequest(event.getStartDateTime(), null);
        descOnly.setEndDateTime(event.getEndDateTime());
        descOnly.setLocation(event.getLocation());
        service.updateEvent(event.getEventId(), descOnly);
        verifyNoInteractions(eventNotifier);

        // Rescheduling start time -> notifies attendees.
        service.updateEvent(event.getEventId(), updateRequest(Instant.now().plus(3, ChronoUnit.DAYS), null));
        verify(eventNotifier, times(1)).eventRescheduledAfterCommit(eq(event), any());
    }

    @Test
    void editingEventKeepsExistingRsvpsIntact() {
        Event event = scheduledEvent(groupId, userId, Instant.now().plus(1, ChronoUnit.DAYS));
        event.addRsvp(EventRsvp.create(event, userId, RsvpStatus.YES));
        event.addRsvp(EventRsvp.create(event, UUID.randomUUID(), RsvpStatus.MAYBE));
        when(eventRepository.findByIdForUpdate(event.getEventId())).thenReturn(Optional.of(event));
        when(eventRepository.saveAndFlush(event)).thenReturn(event);
        when(rsvpRepository.countByEventIdsAndStatus(List.of(event.getEventId()))).thenReturn(List.of());

        UpdateEventRequest req = updateRequest(Instant.now().plus(2, ChronoUnit.DAYS), null);
        req.setTitle("Renamed Event");
        req.setLocation("Updated Venue");
        req.setReminderOffsetsMinutes(List.of(15, 60));

        EventResponse response = service.updateEvent(event.getEventId(), req);
        assertEquals("Renamed Event", response.title());
        assertEquals("Updated Venue", response.location());
        assertEquals(List.of(15, 60), response.reminderOffsetsMinutes());
        assertEquals(2, event.getRsvps().size());
        verify(rsvpRepository, never()).delete(any());
        verify(rsvpRepository, never()).deleteAll(any());
    }

    @Test
    void rejectsStartTimeThatIsNotInFuture() {
        Instant start = Instant.now().minus(1, ChronoUnit.MINUTES);
        CreateEventRequest request = createRequest(start, start.plus(1, ChronoUnit.HOURS));
        assertThrows(InvalidEventDateException.class, () -> service.createEvent(groupId, request));
        verify(eventRepository, never()).saveAndFlush(any());
    }

    @Test
    void rejectsNonMemberBeforeSavingEvent() {
        Instant start = Instant.now().plus(2, ChronoUnit.DAYS);
        CreateEventRequest request = createRequest(start, start.plus(2, ChronoUnit.HOURS));
        when(groupMembershipVerifier.isMember(groupId, userId)).thenReturn(false);

        assertThrows(UserNotGroupMemberException.class, () -> service.createEvent(groupId, request));
        verify(eventRepository, never()).saveAndFlush(any());
        verifyNoInteractions(eventNotifier);
    }

    @Test
    void rejectsEndTimeBeforeStartTime() {
        Instant start = Instant.now().plus(2, ChronoUnit.DAYS);
        CreateEventRequest request = createRequest(start, start.minus(1, ChronoUnit.HOURS));
        assertThrows(InvalidEventDateException.class, () -> service.createEvent(groupId, request));
    }

    @Test
    void nonMemberCannotReadGroupEventsEvenIfCached() {
        when(groupMembershipVerifier.isMember(groupId, userId)).thenReturn(false);

        assertThrows(UserNotGroupMemberException.class, () -> service.getEventsByGroup(groupId, 0, 20));
        verifyNoInteractions(eventCache, eventRepository);
    }

    @Test
    void memberReadsPaginatedGroupEventsWithMaxSizeCap() {
        Event event = scheduledEvent(groupId, userId, Instant.now().plus(1, ChronoUnit.DAYS));
        when(eventCache.getGroupEventsPage(eq(groupId), eq(0), eq(EventService.MAX_PAGE_SIZE), any()))
                .thenReturn(Optional.empty());
        when(eventRepository.findAllByGroupIdOrderByStartDateTimeAsc(eq(groupId), any(Pageable.class)))
                .thenReturn(new PageImpl<>(List.of(event)));

        PageResponse<EventResponse> page = service.getEventsByGroup(groupId, 0, 500);

        assertEquals(1, page.items().size());
        ArgumentCaptor<Pageable> pageableCaptor = ArgumentCaptor.forClass(Pageable.class);
        verify(eventRepository).findAllByGroupIdOrderByStartDateTimeAsc(eq(groupId), pageableCaptor.capture());
        assertEquals(EventService.MAX_PAGE_SIZE, pageableCaptor.getValue().getPageSize());
    }

    @Test
    void nonMemberCannotReadCachedEventById() {
        UUID eventId = UUID.randomUUID();
        EventResponse cached = new EventResponse(eventId, groupId, UUID.randomUUID(), "Private",
                null, "Room", Instant.now().plus(1, ChronoUnit.DAYS),
                Instant.now().plus(1, ChronoUnit.DAYS).plus(1, ChronoUnit.HOURS),
                EventStatus.SCHEDULED, Instant.now(), Instant.now());
        when(eventCache.getEvent(eventId)).thenReturn(Optional.of(cached));
        when(groupMembershipVerifier.isMember(groupId, userId)).thenReturn(false);

        assertThrows(UserNotGroupMemberException.class, () -> service.getEventById(eventId));
    }

    @Test
    void preventsNonCreatorFromUpdatingEvent() {
        Event event = scheduledEvent(groupId, UUID.randomUUID(), Instant.now().plus(1, ChronoUnit.DAYS));
        when(eventRepository.findByIdForUpdate(event.getEventId())).thenReturn(Optional.of(event));
        UpdateEventRequest request = updateRequest(Instant.now().plus(2, ChronoUnit.DAYS), null);

        assertThrows(UnauthorizedEventOperationException.class,
                () -> service.updateEvent(event.getEventId(), request));
        verify(eventRepository, never()).saveAndFlush(any());
    }

    @Test
    void preventsRemovedMemberCreatorFromUpdatingEvent() {
        Event event = scheduledEvent(groupId, userId, Instant.now().plus(1, ChronoUnit.DAYS));
        when(eventRepository.findByIdForUpdate(event.getEventId())).thenReturn(Optional.of(event));
        when(groupMembershipVerifier.isMember(groupId, userId)).thenReturn(false);
        UpdateEventRequest request = updateRequest(Instant.now().plus(2, ChronoUnit.DAYS), null);

        assertThrows(UserNotGroupMemberException.class,
                () -> service.updateEvent(event.getEventId(), request));
    }

    @Test
    void rejectsUpdatingCancelledOrCompletedEvent() {
        Event cancelled = scheduledEvent(groupId, userId, Instant.now().plus(1, ChronoUnit.DAYS));
        cancelled.update("T", null, "Hall", cancelled.getStartDateTime(), cancelled.getEndDateTime(),
                EventStatus.CANCELLED);
        when(eventRepository.findByIdForUpdate(cancelled.getEventId())).thenReturn(Optional.of(cancelled));
        UpdateEventRequest reopen = updateRequest(Instant.now().plus(2, ChronoUnit.DAYS), EventStatus.SCHEDULED);
        assertThrows(EventAlreadyCancelledException.class,
                () -> service.updateEvent(cancelled.getEventId(), reopen));

        Event completed = scheduledEvent(groupId, userId, Instant.now().plus(1, ChronoUnit.DAYS));
        completed.update("T", null, "Hall", completed.getStartDateTime(), completed.getEndDateTime(),
                EventStatus.COMPLETED);
        when(eventRepository.findByIdForUpdate(completed.getEventId())).thenReturn(Optional.of(completed));
        assertThrows(InvalidEventStateException.class,
                () -> service.updateEvent(completed.getEventId(), reopen));
    }

    @Test
    void rejectsReschedulingEventToPast() {
        Event event = scheduledEvent(groupId, userId, Instant.now().plus(1, ChronoUnit.DAYS));
        when(eventRepository.findByIdForUpdate(event.getEventId())).thenReturn(Optional.of(event));
        UpdateEventRequest past = updateRequest(Instant.now().minus(1, ChronoUnit.HOURS), null);

        assertThrows(InvalidEventDateException.class, () -> service.updateEvent(event.getEventId(), past));
    }

    @Test
    void updateEventReturnsFreshUpdatedAtAndPublishesPollUpdate() {
        Instant oldUpdatedAt = Instant.now().minus(10, ChronoUnit.MINUTES);
        Event event = scheduledEvent(groupId, userId, Instant.now().plus(1, ChronoUnit.DAYS));
        setField(event, "updatedAt", oldUpdatedAt);
        when(eventRepository.findByIdForUpdate(event.getEventId())).thenReturn(Optional.of(event));
        when(eventRepository.saveAndFlush(event)).thenReturn(event);
        when(rsvpRepository.countByEventIdsAndStatus(List.of(event.getEventId()))).thenReturn(List.of());
        UpdateEventRequest request = updateRequest(Instant.now().plus(2, ChronoUnit.DAYS), EventStatus.CANCELLED);

        EventResponse response = service.updateEvent(event.getEventId(), request);

        assertEquals(EventStatus.CANCELLED, response.status());
        assertNotNull(response.updatedAt());
        assertTrue(response.updatedAt().isAfter(oldUpdatedAt));
        verify(eventRepository).saveAndFlush(event);
        verify(eventCache).invalidateEventAndGroupAfterCommit(event.getEventId(), groupId);
        verify(eventNotifier).eventCancelledAfterCommit(event);
        verify(pollPublisher).publishUpdatedAfterCommit(any());
    }

    @Test
    void deleteEventChecksCreatorAndMembershipAndInvalidatesCaches() {
        Event event = scheduledEvent(groupId, userId, Instant.now().plus(1, ChronoUnit.DAYS));
        when(eventRepository.findByIdForUpdate(event.getEventId())).thenReturn(Optional.of(event));

        service.deleteEvent(event.getEventId());

        verify(eventRepository).delete(event);
        verify(eventCache).invalidateDeletedEventAfterCommit(event.getEventId(), groupId);
        verify(eventNotifier).eventDeletedAfterCommit(event);
    }

    @Test
    void deletingACancelledEventNotifiesNobodyAgain() {
        Event event = scheduledEvent(groupId, userId, Instant.now().plus(1, ChronoUnit.DAYS));
        event.update(event.getTitle(), event.getDescription(), event.getLocation(),
                event.getStartDateTime(), event.getEndDateTime(), EventStatus.CANCELLED);
        when(eventRepository.findByIdForUpdate(event.getEventId())).thenReturn(Optional.of(event));

        service.deleteEvent(event.getEventId());

        verify(eventRepository).delete(event);
        verifyNoInteractions(eventNotifier);
    }

    @Test
    void deleteEventsForDeletedGroupIsIdempotent() {
        when(eventRepository.findAllByGroupId(groupId)).thenReturn(List.of());
        assertEquals(0, service.deleteEventsForDeletedGroup(groupId));
        verify(eventRepository, never()).deleteAll(any());

        Event e1 = scheduledEvent(groupId, userId, Instant.now().plus(1, ChronoUnit.DAYS));
        when(eventRepository.findAllByGroupId(groupId)).thenReturn(List.of(e1));
        assertEquals(1, service.deleteEventsForDeletedGroup(groupId));
        verify(eventRepository).deleteAll(List.of(e1));
        verify(eventCache).invalidateDeletedEventAfterCommit(e1.getEventId(), groupId);
    }

    private CreateEventRequest createRequest(Instant start, Instant end) {
        CreateEventRequest request = new CreateEventRequest();
        request.setTitle("CircleUp meetup");
        request.setLocation("Community Hall");
        request.setStartDateTime(start);
        request.setEndDateTime(end);
        return request;
    }

    private UpdateEventRequest updateRequest(Instant start, EventStatus status) {
        UpdateEventRequest request = new UpdateEventRequest();
        request.setTitle("Updated meetup");
        request.setLocation("Main Hall");
        request.setStartDateTime(start);
        request.setEndDateTime(start.plus(1, ChronoUnit.HOURS));
        request.setStatus(status);
        return request;
    }

    private static Event scheduledEvent(UUID groupId, UUID creatorId, Instant start) {
        Event event = Event.create(groupId, creatorId, "Event", null, "Hall",
                start, start.plus(1, ChronoUnit.HOURS));
        setField(event, "eventId", UUID.randomUUID());
        setField(event, "createdAt", Instant.now());
        setField(event, "updatedAt", Instant.now());
        return event;
    }

    private static void setField(Object target, String name, Object value) {
        try {
            Field field = Event.class.getDeclaredField(name);
            field.setAccessible(true);
            field.set(target, value);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
    }
}
