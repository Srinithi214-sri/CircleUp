package com.example.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.example.cache.EventCache;
import com.example.dto.RSVPListResponse;
import com.example.dto.RSVPResponse;
import com.example.dto.RSVPSummaryResponse;
import com.example.entity.Event;
import com.example.entity.EventRsvp;
import com.example.entity.EventStatus;
import com.example.entity.RsvpStatus;
import com.example.exception.EventAlreadyCancelledException;
import com.example.exception.GroupMembershipVerificationUnavailableException;
import com.example.exception.InvalidEventStateException;
import com.example.exception.UnauthorizedEventOperationException;
import com.example.exception.UserNotGroupMemberException;
import com.example.repository.EventRSVPRepository;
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
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class EventRSVPServiceTest {
    @Mock EventService eventService;
    @Mock EventRSVPRepository rsvpRepository;
    @Mock GroupMembershipVerifier membershipVerifier;
    @Mock CurrentUserProvider currentUserProvider;
    @Mock EventCache eventCache;
    @Mock EventPollPublisher pollPublisher;

    private EventRSVPService service;
    private final UUID eventId = UUID.randomUUID();
    private final UUID userId = UUID.randomUUID();
    private Event event;

    @BeforeEach
    void setUp() {
        service = new EventRSVPService(eventService, rsvpRepository, membershipVerifier,
                currentUserProvider, eventCache, pollPublisher);
        Instant start = Instant.now().plus(1, ChronoUnit.DAYS);
        event = Event.create(UUID.randomUUID(), UUID.randomUUID(), "Event", null, "Hall",
                start, start.plus(1, ChronoUnit.HOURS));
        setField(event, "eventId", eventId);
        lenient().when(eventService.requireEvent(eventId)).thenReturn(event);
        lenient().when(eventService.requireEventForReadLock(eventId)).thenReturn(event);
        lenient().when(currentUserProvider.currentUserId()).thenReturn(userId);
        lenient().when(membershipVerifier.isMember(event.getGroupId(), userId)).thenReturn(true);
    }

    @Test
    void submitsRsvpUsingAtomicUpsertAndPublishesUpdate() {
        when(rsvpRepository.upsertRsvp(any(), eq(eventId), eq(userId), eq("NO"), any())).thenReturn(1);
        when(rsvpRepository.countByEventIdsAndStatus(List.of(eventId))).thenReturn(List.of());

        RSVPResponse response = service.submit(eventId, RsvpStatus.NO);

        assertEquals(userId, response.userId());
        assertEquals(RsvpStatus.NO, response.status());
        verify(rsvpRepository).upsertRsvp(any(), eq(eventId), eq(userId), eq("NO"), any());
        verify(eventCache).invalidateRsvpCountsAfterCommit(eventId);
        verify(pollPublisher).publishUpdatedAfterCommit(any());
    }

    @Test
    void doesNotAcceptRsvpForCancelledOrCompletedEvent() {
        event.update("Event", null, "Hall", event.getStartDateTime(), event.getEndDateTime(), EventStatus.CANCELLED);
        assertThrows(EventAlreadyCancelledException.class, () -> service.submit(eventId, RsvpStatus.YES));
        verify(rsvpRepository, never()).upsertRsvp(any(), any(), any(), any(), any());

        event.update("Event", null, "Hall", event.getStartDateTime(), event.getEndDateTime(), EventStatus.COMPLETED);
        assertThrows(InvalidEventStateException.class, () -> service.submit(eventId, RsvpStatus.YES));
        verify(rsvpRepository, never()).upsertRsvp(any(), any(), any(), any(), any());
    }

    @Test
    void rejectsNonMemberSubmittingRsvp() {
        when(membershipVerifier.isMember(event.getGroupId(), userId)).thenReturn(false);

        assertThrows(UnauthorizedEventOperationException.class, () -> service.submit(eventId, RsvpStatus.MAYBE));
        verify(rsvpRepository, never()).upsertRsvp(any(), any(), any(), any(), any());
    }

    @Test
    void reportsMembershipAsUnavailableInsteadOfAssumingMembership() {
        when(membershipVerifier.isMember(event.getGroupId(), userId))
                .thenThrow(new GroupMembershipVerificationUnavailableException());

        assertThrows(GroupMembershipVerificationUnavailableException.class,
                () -> service.submit(eventId, RsvpStatus.YES));
        verify(rsvpRepository, never()).upsertRsvp(any(), any(), any(), any(), any());
    }

    @Test
    void nonMemberCannotReadPoll() {
        when(membershipVerifier.isMember(event.getGroupId(), userId)).thenReturn(false);

        assertThrows(UserNotGroupMemberException.class, () -> service.getPoll(eventId));
        verifyNoInteractions(rsvpRepository);
    }

    @Test
    void getPollComputesCountsFromDatabaseRowsNeverStaleCache() {
        // Even if cache held stale counts (e.g., 99 YES), getPoll MUST ignore it and match the DB lists.
        lenient().when(eventCache.getRsvpCounts(eventId))
                .thenReturn(Optional.of(new RSVPSummaryResponse(99, 0, 0, 99)));
        when(rsvpRepository.findAllByEvent_EventIdOrderByCreatedAtAsc(eventId)).thenReturn(List.of(
                EventRsvp.create(event, userId, RsvpStatus.YES),
                EventRsvp.create(event, UUID.randomUUID(), RsvpStatus.NO),
                EventRsvp.create(event, UUID.randomUUID(), RsvpStatus.MAYBE)));

        RSVPListResponse result = service.getPoll(eventId);

        assertEquals(1, result.yes().size());
        assertEquals(1, result.no().size());
        assertEquals(1, result.maybe().size());
        assertEquals(1, result.summary().yesCount());
        assertEquals(1, result.summary().noCount());
        assertEquals(1, result.summary().maybeCount());
        assertEquals(3, result.summary().totalResponses());
        verify(eventCache, never()).getRsvpCounts(eventId);
    }

    @Test
    void getMemberRsvpAllowsOwnerAndCreatorOnly() {
        UUID otherUser = UUID.randomUUID();
        assertThrows(UnauthorizedEventOperationException.class, () -> service.getMemberRsvp(eventId, otherUser));

        EventRsvp own = EventRsvp.create(event, userId, RsvpStatus.YES);
        when(rsvpRepository.findByEvent_EventIdAndUserId(eventId, userId)).thenReturn(Optional.of(own));
        assertEquals(RsvpStatus.YES, service.getMemberRsvp(eventId, userId).status());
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
