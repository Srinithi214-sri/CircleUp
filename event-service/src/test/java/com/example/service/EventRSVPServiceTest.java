package com.example.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.example.cache.EventCache;
import com.example.dto.RSVPListResponse;
import com.example.dto.RSVPResponse;
import com.example.entity.Event;
import com.example.entity.EventRsvp;
import com.example.entity.EventStatus;
import com.example.entity.RsvpStatus;
import com.example.exception.EventAlreadyCancelledException;
import com.example.exception.GroupMembershipVerificationUnavailableException;
import com.example.exception.UnauthorizedEventOperationException;
import com.example.repository.EventRSVPRepository;
import com.example.security.CurrentUserProvider;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class EventRSVPServiceTest {
    @Mock EventService eventService;
    @Mock EventRSVPRepository rsvpRepository;
    @Mock GroupMembershipVerifier membershipVerifier;
    @Mock CurrentUserProvider currentUserProvider;
    @Mock EventCache eventCache;
    private EventRSVPService service;
    private final UUID eventId = UUID.randomUUID();
    private final UUID userId = UUID.randomUUID();
    private Event event;

    @BeforeEach
    void setUp() {
        service = new EventRSVPService(eventService, rsvpRepository, membershipVerifier, currentUserProvider, eventCache);
        event = Event.create(UUID.randomUUID(), UUID.randomUUID(), "Event", null, "Hall",
                LocalDateTime.now().plusDays(1), LocalDateTime.now().plusDays(1).plusHours(1));
        lenient().when(eventService.requireEvent(eventId)).thenReturn(event);
        lenient().when(currentUserProvider.currentUserId()).thenReturn(userId);
        lenient().when(membershipVerifier.isMember(event.getGroupId(), userId)).thenReturn(true);
    }

    @Test
    void createsAndChangesRsvpWithoutCreatingDuplicate() {
        EventRsvp existing = EventRsvp.create(event, userId, RsvpStatus.YES);
        when(rsvpRepository.findByEvent_EventIdAndUserId(eventId, userId)).thenReturn(Optional.of(existing));
        when(rsvpRepository.save(any(EventRsvp.class))).thenAnswer(invocation -> invocation.getArgument(0));

        RSVPResponse response = service.submit(eventId, RsvpStatus.NO);

        assertEquals(RsvpStatus.NO, response.status());
        verify(rsvpRepository).save(existing);
    }

    @Test
    void recordsMissingResponseAsNewExplicitMaybe() {
        when(rsvpRepository.findByEvent_EventIdAndUserId(eventId, userId)).thenReturn(Optional.empty());
        when(rsvpRepository.save(any(EventRsvp.class))).thenAnswer(invocation -> invocation.getArgument(0));

        RSVPResponse response = service.submit(eventId, RsvpStatus.MAYBE);

        assertEquals(userId, response.userId());
        assertEquals(RsvpStatus.MAYBE, response.status());
    }

    @Test
    void doesNotAcceptRsvpForCancelledEvent() {
        Event cancelled = Event.create(UUID.randomUUID(), UUID.randomUUID(), "Event", null, "Hall",
                LocalDateTime.now().plusDays(1), LocalDateTime.now().plusDays(1).plusHours(1));
        cancelled.update("Event", null, "Hall", cancelled.getStartDateTime(), cancelled.getEndDateTime(),
                EventStatus.CANCELLED);
        when(eventService.requireEvent(eventId)).thenReturn(cancelled);

        assertThrows(EventAlreadyCancelledException.class, () -> service.submit(eventId, RsvpStatus.YES));
        verify(rsvpRepository, never()).save(any());
    }

    @Test
    void reportsMembershipAsUnavailableInsteadOfAssumingMembership() {
        when(membershipVerifier.isMember(event.getGroupId(), userId))
                .thenThrow(new GroupMembershipVerificationUnavailableException());

        assertThrows(GroupMembershipVerificationUnavailableException.class,
                () -> service.submit(eventId, RsvpStatus.YES));
        verify(rsvpRepository, never()).save(any());
    }

    @Test
    void outsidersCannotSeeWhoIsComing() {
        doThrow(new UnauthorizedEventOperationException("Only members of the group can see its events"))
                .when(eventService).requireMember(event.getGroupId());

        assertThrows(UnauthorizedEventOperationException.class, () -> service.getPoll(eventId));
        verifyNoInteractions(rsvpRepository);
    }

    @Test
    void groupsPollResultsAndCountsOnlyExplicitResponses() {
        when(eventCache.getRsvpCounts(eventId)).thenReturn(Optional.empty());
        when(rsvpRepository.findAllByEvent_EventIdOrderByCreatedAtAsc(eventId)).thenReturn(List.of(
                EventRsvp.create(event, userId, RsvpStatus.YES),
                EventRsvp.create(event, UUID.randomUUID(), RsvpStatus.NO),
                EventRsvp.create(event, UUID.randomUUID(), RsvpStatus.MAYBE)));

        RSVPListResponse result = service.getPoll(eventId);

        assertEquals(1, result.yes().size());
        assertEquals(1, result.no().size());
        assertEquals(1, result.maybe().size());
        assertEquals(3, result.summary().totalResponses());
    }
}
