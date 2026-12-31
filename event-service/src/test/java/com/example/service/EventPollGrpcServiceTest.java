package com.example.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

import com.example.dto.RSVPListResponse;
import com.example.dto.RSVPResponse;
import com.example.dto.RSVPSummaryResponse;
import com.example.entity.Event;
import com.example.entity.RsvpStatus;
import com.example.event.grpc.EventCallContextReply;
import com.example.event.grpc.EventPollSummary;
import com.example.event.grpc.GetEventCallContextRequest;
import com.example.event.grpc.GetEventPollDetailsRequest;
import com.example.event.grpc.GetPollSummariesReply;
import com.example.event.grpc.GetPollSummariesRequest;
import com.example.event.grpc.SubmitVoteRequest;
import com.example.exception.EventAlreadyCancelledException;
import com.example.exception.EventNotFoundException;
import com.example.exception.UnauthorizedEventOperationException;
import com.example.security.CurrentUserProvider;
import io.grpc.Status;
import io.grpc.StatusRuntimeException;
import io.grpc.stub.StreamObserver;
import java.lang.reflect.Field;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class EventPollGrpcServiceTest {
    @Mock EventRSVPService rsvpService;
    @Mock EventService eventService;
    @Mock GroupMembershipVerifier membershipVerifier;
    @Mock CurrentUserProvider currentUserProvider;

    private EventPollGrpcService grpcService;
    private final UUID userId = UUID.randomUUID();
    private final UUID groupId = UUID.randomUUID();
    private final UUID eventId = UUID.randomUUID();
    private Event event;

    @BeforeEach
    void setUp() {
        grpcService = new EventPollGrpcService(rsvpService, eventService, membershipVerifier, currentUserProvider);
        Instant start = Instant.now().plus(1, ChronoUnit.DAYS);
        event = Event.create(groupId, userId, "Match", "Cricket", "Field",
                start, start.plus(2, ChronoUnit.HOURS));
        try {
            Field f = Event.class.getDeclaredField("eventId");
            f.setAccessible(true);
            f.set(event, eventId);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
    }

    @Test
    void submitVoteReturnsUpdatedSummary() {
        when(rsvpService.submit(eventId, RsvpStatus.YES)).thenReturn(new RSVPResponse(userId, RsvpStatus.YES));
        when(eventService.requireEvent(eventId)).thenReturn(event);
        when(rsvpService.getCounts(eventId)).thenReturn(new RSVPSummaryResponse(2, 1, 0, 3));

        CapturingObserver<EventPollSummary> observer = new CapturingObserver<>();
        grpcService.submitVote(SubmitVoteRequest.newBuilder()
                .setEventId(eventId.toString()).setStatus("YES").build(), observer);

        assertNull(observer.error);
        assertNotNull(observer.value);
        assertEquals(2, observer.value.getYesCount());
        assertEquals(1, observer.value.getNoCount());
        assertEquals("YES", observer.value.getMyVote());
    }

    @Test
    void submitVoteMapsErrorsToProperGrpcStatuses() {
        CapturingObserver<EventPollSummary> badId = new CapturingObserver<>();
        grpcService.submitVote(SubmitVoteRequest.newBuilder().setEventId("not-a-uuid").setStatus("YES").build(), badId);
        assertEquals(Status.Code.INVALID_ARGUMENT, ((StatusRuntimeException) badId.error).getStatus().getCode());

        CapturingObserver<EventPollSummary> badStatus = new CapturingObserver<>();
        grpcService.submitVote(SubmitVoteRequest.newBuilder().setEventId(eventId.toString()).setStatus("NOPE").build(), badStatus);
        assertEquals(Status.Code.INVALID_ARGUMENT, ((StatusRuntimeException) badStatus.error).getStatus().getCode());

        when(rsvpService.submit(eventId, RsvpStatus.NO)).thenThrow(new EventAlreadyCancelledException());
        CapturingObserver<EventPollSummary> cancelled = new CapturingObserver<>();
        grpcService.submitVote(SubmitVoteRequest.newBuilder().setEventId(eventId.toString()).setStatus("NO").build(), cancelled);
        assertEquals(Status.Code.FAILED_PRECONDITION, ((StatusRuntimeException) cancelled.error).getStatus().getCode());

        when(rsvpService.submit(eventId, RsvpStatus.MAYBE)).thenThrow(new UnauthorizedEventOperationException("denied"));
        CapturingObserver<EventPollSummary> forbidden = new CapturingObserver<>();
        grpcService.submitVote(SubmitVoteRequest.newBuilder().setEventId(eventId.toString()).setStatus("MAYBE").build(), forbidden);
        assertEquals(Status.Code.PERMISSION_DENIED, ((StatusRuntimeException) forbidden.error).getStatus().getCode());

        when(rsvpService.submit(eventId, RsvpStatus.YES)).thenThrow(new EventNotFoundException(eventId));
        CapturingObserver<EventPollSummary> missing = new CapturingObserver<>();
        grpcService.submitVote(SubmitVoteRequest.newBuilder().setEventId(eventId.toString()).setStatus("YES").build(), missing);
        assertEquals(Status.Code.NOT_FOUND, ((StatusRuntimeException) missing.error).getStatus().getCode());
    }

    @Test
    void getPollSummariesFiltersOutNonMemberGroups() {
        when(currentUserProvider.currentUserId()).thenReturn(userId);
        when(eventService.findEventsByIds(List.of(eventId))).thenReturn(Map.of(eventId, event));
        when(rsvpService.getCountsByEventIds(List.of(eventId))).thenReturn(Map.of(eventId, new RSVPSummaryResponse(1, 0, 0, 1)));
        when(rsvpService.getUserVotesByEventIds(List.of(eventId), userId)).thenReturn(Map.of(eventId, RsvpStatus.YES));
        when(membershipVerifier.isMember(groupId, userId)).thenReturn(true);

        CapturingObserver<GetPollSummariesReply> allowed = new CapturingObserver<>();
        grpcService.getPollSummaries(GetPollSummariesRequest.newBuilder().addEventIds(eventId.toString()).build(), allowed);
        assertEquals(1, allowed.value.getSummariesCount());
        assertEquals("YES", allowed.value.getSummaries(0).getMyVote());

        when(membershipVerifier.isMember(groupId, userId)).thenReturn(false);
        CapturingObserver<GetPollSummariesReply> denied = new CapturingObserver<>();
        grpcService.getPollSummaries(GetPollSummariesRequest.newBuilder().addEventIds(eventId.toString()).build(), denied);
        assertEquals(0, denied.value.getSummariesCount());
    }

    @Test
    void getEventPollDetailsRejectsNonMemberWithPermissionDenied() {
        when(currentUserProvider.currentUserId()).thenReturn(userId);
        when(eventService.requireEvent(eventId)).thenReturn(event);
        when(membershipVerifier.isMember(any(), any())).thenReturn(false);

        CapturingObserver<EventPollSummary> observer = new CapturingObserver<>();
        grpcService.getEventPollDetails(GetEventPollDetailsRequest.newBuilder()
                .setEventId(eventId.toString()).build(), observer);

        assertEquals(Status.Code.PERMISSION_DENIED, ((StatusRuntimeException) observer.error).getStatus().getCode());
    }

    @Test
    void getEventCallContextReturnsYesUsersAndCreatorForMember() {
        UUID yesUser = UUID.randomUUID();
        when(currentUserProvider.currentUserId()).thenReturn(userId);
        when(eventService.requireEvent(eventId)).thenReturn(event);
        when(membershipVerifier.isMember(groupId, userId)).thenReturn(true);
        when(rsvpService.getPoll(eventId)).thenReturn(new RSVPListResponse(
                eventId,
                List.of(new RSVPResponse(userId, RsvpStatus.YES), new RSVPResponse(yesUser, RsvpStatus.YES)),
                List.of(),
                List.of(),
                new RSVPSummaryResponse(2, 0, 0, 2)
        ));

        CapturingObserver<EventCallContextReply> observer = new CapturingObserver<>();
        grpcService.getEventCallContext(GetEventCallContextRequest.newBuilder()
                .setEventId(eventId.toString()).build(), observer);

        assertNull(observer.error);
        assertNotNull(observer.value);
        assertEquals(eventId.toString(), observer.value.getEventId());
        assertEquals(groupId.toString(), observer.value.getGroupId());
        assertEquals(userId.toString(), observer.value.getCreatedByUserId());
        assertEquals("Match", observer.value.getTitle());
        assertEquals(event.getStatus().name(), observer.value.getEventStatus());
        assertEquals(List.of(userId.toString(), yesUser.toString()), observer.value.getYesUserIdsList());
    }

    @Test
    void getEventCallContextRejectsNonMemberAndInvalidUuid() {
        CapturingObserver<EventCallContextReply> invalid = new CapturingObserver<>();
        grpcService.getEventCallContext(GetEventCallContextRequest.newBuilder()
                .setEventId("bad-uuid").build(), invalid);
        assertEquals(Status.Code.INVALID_ARGUMENT, ((StatusRuntimeException) invalid.error).getStatus().getCode());

        when(currentUserProvider.currentUserId()).thenReturn(userId);
        when(eventService.requireEvent(eventId)).thenReturn(event);
        when(membershipVerifier.isMember(groupId, userId)).thenReturn(false);

        CapturingObserver<EventCallContextReply> denied = new CapturingObserver<>();
        grpcService.getEventCallContext(GetEventCallContextRequest.newBuilder()
                .setEventId(eventId.toString()).build(), denied);
        assertEquals(Status.Code.PERMISSION_DENIED, ((StatusRuntimeException) denied.error).getStatus().getCode());
    }

    private static class CapturingObserver<T> implements StreamObserver<T> {
        T value;
        Throwable error;

        @Override
        public void onNext(T value) {
            this.value = value;
        }

        @Override
        public void onError(Throwable error) {
            this.error = error;
        }

        @Override
        public void onCompleted() {
        }
    }
}
