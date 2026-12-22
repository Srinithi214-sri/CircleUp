package com.example.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.example.cache.EventCache;
import com.example.dto.EventRequest;
import com.example.dto.EventResponse;
import com.example.entity.Event;
import com.example.entity.EventRsvp;
import com.example.entity.RsvpStatus;
import com.example.exception.InvalidEventDateException;
import com.example.exception.UnauthorizedEventOperationException;
import com.example.exception.UserNotGroupMemberException;
import com.example.repository.EventRepository;
import com.example.repository.EventRSVPRepository;
import com.example.security.CurrentUserProvider;
import java.time.LocalDateTime;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class EventServiceTest {
    @Mock EventRepository eventRepository;
    @Mock EventRSVPRepository rsvpRepository;
    @Mock CurrentUserProvider currentUserProvider;
    @Mock EventCache eventCache;
    @Mock GroupMembershipVerifier groupMembershipVerifier;
    private EventService service;
    private final UUID userId = UUID.randomUUID();

    @BeforeEach
    void setUp() {
        service = new EventService(eventRepository, rsvpRepository, currentUserProvider,
                groupMembershipVerifier, eventCache);
        lenient().when(currentUserProvider.currentUserId()).thenReturn(userId);
        lenient().when(groupMembershipVerifier.isMember(any(), any())).thenReturn(true);
    }

    @Test
    void createsEventWithAuthenticatedCreatorYesRsvp() {
        EventRequest request = request(LocalDateTime.now().plusDays(2), LocalDateTime.now().plusDays(2).plusHours(2));
        when(eventRepository.save(any(Event.class))).thenAnswer(invocation -> invocation.getArgument(0));
        when(rsvpRepository.save(any(EventRsvp.class))).thenAnswer(invocation -> invocation.getArgument(0));

        EventResponse response = service.createEvent(UUID.randomUUID(), request);

        assertEquals(userId, response.createdBy());
        ArgumentCaptor<EventRsvp> rsvpCaptor = ArgumentCaptor.forClass(EventRsvp.class);
        verify(rsvpRepository).save(rsvpCaptor.capture());
        assertEquals(userId, rsvpCaptor.getValue().getUserId());
        assertEquals(RsvpStatus.YES, rsvpCaptor.getValue().getStatus());
    }

    @Test
    void rejectsStartTimeThatIsNotInFuture() {
        EventRequest request = request(LocalDateTime.now().minusMinutes(1), LocalDateTime.now().plusHours(1));
        assertThrows(InvalidEventDateException.class, () -> service.createEvent(UUID.randomUUID(), request));
        verify(eventRepository, never()).save(any());
    }

    @Test
    void rejectsNonMemberBeforeSavingEvent() {
        UUID groupId = UUID.randomUUID();
        EventRequest request = request(LocalDateTime.now().plusDays(2), LocalDateTime.now().plusDays(2).plusHours(2));
        when(groupMembershipVerifier.isMember(groupId, userId)).thenReturn(false);

        assertThrows(UserNotGroupMemberException.class, () -> service.createEvent(groupId, request));
        verify(eventRepository, never()).save(any());
    }

    @Test
    void rejectsEndTimeBeforeStartTime() {
        EventRequest request = request(LocalDateTime.now().plusDays(2), LocalDateTime.now().plusDays(1));
        assertThrows(InvalidEventDateException.class, () -> service.createEvent(UUID.randomUUID(), request));
    }

    @Test
    void preventsNonCreatorFromUpdatingEvent() {
        UUID anotherUser = UUID.randomUUID();
        Event event = Event.create(UUID.randomUUID(), anotherUser, "Title", null, "Hall",
                LocalDateTime.now().plusDays(1), LocalDateTime.now().plusDays(1).plusHours(1));
        when(eventRepository.findById(any())).thenReturn(Optional.of(event));
        EventRequest request = request(LocalDateTime.now().plusDays(2), LocalDateTime.now().plusDays(2).plusHours(1));

        assertThrows(UnauthorizedEventOperationException.class,
                () -> service.updateEvent(UUID.randomUUID(), request));
        verify(eventRepository, never()).save(any());
    }

    private EventRequest request(LocalDateTime start, LocalDateTime end) {
        EventRequest request = new EventRequest();
        request.setTitle("CircleUp meetup");
        request.setLocation("Community Hall");
        request.setStartDateTime(start);
        request.setEndDateTime(end);
        return request;
    }
}
