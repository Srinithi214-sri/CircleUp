package com.example.service;

import com.example.dto.RSVPListResponse;
import com.example.dto.RSVPSummaryResponse;
import com.example.entity.Event;
import com.example.entity.RsvpStatus;
import com.example.event.grpc.EventCallContextReply;
import com.example.event.grpc.EventPollServiceGrpc;
import com.example.event.grpc.EventPollSummary;
import com.example.event.grpc.GetEventCallContextRequest;
import com.example.event.grpc.GetEventPollDetailsRequest;
import com.example.event.grpc.GetPollSummariesReply;
import com.example.event.grpc.GetPollSummariesRequest;
import com.example.event.grpc.SubmitVoteRequest;
import com.example.exception.EventAlreadyCancelledException;
import com.example.exception.EventNotFoundException;
import com.example.exception.GroupMembershipVerificationUnavailableException;
import com.example.exception.InvalidUserIdentityException;
import com.example.exception.RsvpDeadlinePassedException;
import com.example.exception.UnauthorizedEventOperationException;
import com.example.exception.UserNotGroupMemberException;
import com.example.security.CurrentUserProvider;
import io.grpc.Status;
import io.grpc.stub.StreamObserver;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import org.springframework.grpc.server.service.GrpcService;

/**
 * Exposes circleup.event.EventPollService for chat-service.
 * Spring gRPC OAuth2 validates the forwarded Bearer JWT before these RPCs run.
 */
@GrpcService
public class EventPollGrpcService extends EventPollServiceGrpc.EventPollServiceImplBase {
    private final EventRSVPService rsvpService;
    private final EventService eventService;
    private final GroupMembershipVerifier membershipVerifier;
    private final CurrentUserProvider currentUserProvider;

    public EventPollGrpcService(EventRSVPService rsvpService,
                                EventService eventService,
                                GroupMembershipVerifier membershipVerifier,
                                CurrentUserProvider currentUserProvider) {
        this.rsvpService = rsvpService;
        this.eventService = eventService;
        this.membershipVerifier = membershipVerifier;
        this.currentUserProvider = currentUserProvider;
    }

    @Override
    public void submitVote(SubmitVoteRequest request, StreamObserver<EventPollSummary> observer) {
        try {
            UUID eventId = parseUuid("event_id", request.getEventId());
            RsvpStatus status = parseStatus(request.getStatus());
            rsvpService.submit(eventId, status);

            Event event = eventService.requireEvent(eventId);
            RSVPSummaryResponse counts = rsvpService.getCounts(eventId);
            observer.onNext(toSummary(event, counts, status.name()));
            observer.onCompleted();
        } catch (RuntimeException exception) {
            observer.onError(toGrpcError(exception));
        }
    }

    @Override
    public void getPollSummaries(GetPollSummariesRequest request, StreamObserver<GetPollSummariesReply> observer) {
        try {
            UUID userId = currentUserProvider.currentUserId();
            List<UUID> eventIds = new ArrayList<>();
            for (String raw : request.getEventIdsList()) {
                eventIds.add(parseUuid("event_id", raw));
            }
            if (eventIds.isEmpty()) {
                observer.onNext(GetPollSummariesReply.getDefaultInstance());
                observer.onCompleted();
                return;
            }

            Map<UUID, Event> events = eventService.findEventsByIds(eventIds);
            Map<UUID, RSVPSummaryResponse> countsMap = rsvpService.getCountsByEventIds(eventIds);
            Map<UUID, RsvpStatus> myVotes = rsvpService.getUserVotesByEventIds(eventIds, userId);

            GetPollSummariesReply.Builder reply = GetPollSummariesReply.newBuilder();
            for (UUID eventId : eventIds) {
                Event event = events.get(eventId);
                if (event == null) {
                    continue;
                }
                if (!membershipVerifier.isMember(event.getGroupId(), userId)) {
                    continue;
                }
                RSVPSummaryResponse counts = countsMap.getOrDefault(eventId, new RSVPSummaryResponse(0, 0, 0, 0));
                RsvpStatus myVote = myVotes.get(eventId);
                reply.addSummaries(toSummary(event, counts, myVote != null ? myVote.name() : ""));
            }
            observer.onNext(reply.build());
            observer.onCompleted();
        } catch (RuntimeException exception) {
            observer.onError(toGrpcError(exception));
        }
    }

    @Override
    public void getEventPollDetails(GetEventPollDetailsRequest request, StreamObserver<EventPollSummary> observer) {
        try {
            UUID userId = currentUserProvider.currentUserId();
            UUID eventId = parseUuid("event_id", request.getEventId());
            Event event = eventService.requireEvent(eventId);
            if (!membershipVerifier.isMember(event.getGroupId(), userId)) {
                throw new UserNotGroupMemberException(event.getGroupId());
            }
            RSVPSummaryResponse counts = rsvpService.getCounts(eventId);
            RsvpStatus myVote = rsvpService.getUserVotesByEventIds(List.of(eventId), userId).get(eventId);
            observer.onNext(toSummary(event, counts, myVote != null ? myVote.name() : ""));
            observer.onCompleted();
        } catch (RuntimeException exception) {
            observer.onError(toGrpcError(exception));
        }
    }

    @Override
    public void getEventCallContext(GetEventCallContextRequest request,
                                    StreamObserver<EventCallContextReply> observer) {
        try {
            UUID userId = currentUserProvider.currentUserId();
            UUID eventId = parseUuid("event_id", request.getEventId());
            Event event = eventService.requireEvent(eventId);
            if (!membershipVerifier.isMember(event.getGroupId(), userId)) {
                throw new UserNotGroupMemberException(event.getGroupId());
            }
            RSVPListResponse poll = rsvpService.getPoll(eventId);
            EventCallContextReply.Builder reply = EventCallContextReply.newBuilder()
                    .setEventId(event.getEventId().toString())
                    .setGroupId(event.getGroupId().toString())
                    .setCreatedByUserId(event.getCreatedBy().toString())
                    .setTitle(event.getTitle())
                    .setEventStatus(event.getStatus().name());
            poll.yes().forEach(r -> reply.addYesUserIds(r.userId().toString()));
            observer.onNext(reply.build());
            observer.onCompleted();
        } catch (RuntimeException exception) {
            observer.onError(toGrpcError(exception));
        }
    }

    private static EventPollSummary toSummary(Event event, RSVPSummaryResponse counts, String myVote) {
        return EventPollSummary.newBuilder()
                .setEventId(event.getEventId().toString())
                .setGroupId(event.getGroupId().toString())
                .setTitle(event.getTitle())
                .setLocation(event.getLocation())
                .setStartDateTime(event.getStartDateTime().toString())
                .setEndDateTime(event.getEndDateTime().toString())
                .setEventStatus(event.getStatus().name())
                .setYesCount(counts.yesCount())
                .setNoCount(counts.noCount())
                .setMaybeCount(counts.maybeCount())
                .setTotalCount(counts.totalResponses())
                .setMyVote(myVote != null ? myVote : "")
                .build();
    }

    private static UUID parseUuid(String field, String value) {
        try {
            return UUID.fromString(value);
        } catch (IllegalArgumentException exception) {
            throw Status.INVALID_ARGUMENT.withDescription(field + " must be a valid UUID").asRuntimeException();
        }
    }

    private static RsvpStatus parseStatus(String raw) {
        if (raw == null || raw.isBlank()) {
            throw Status.INVALID_ARGUMENT.withDescription("status must be YES, NO, or MAYBE").asRuntimeException();
        }
        try {
            return RsvpStatus.valueOf(raw.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException exception) {
            throw Status.INVALID_ARGUMENT.withDescription("status must be YES, NO, or MAYBE").asRuntimeException();
        }
    }

    private static Throwable toGrpcError(RuntimeException exception) {
        if (exception instanceof io.grpc.StatusRuntimeException statusException) {
            return statusException;
        }
        if (exception instanceof EventNotFoundException) {
            return Status.NOT_FOUND.withDescription(exception.getMessage()).asRuntimeException();
        }
        if (exception instanceof UnauthorizedEventOperationException
                || exception instanceof UserNotGroupMemberException) {
            return Status.PERMISSION_DENIED.withDescription(exception.getMessage()).asRuntimeException();
        }
        if (exception instanceof EventAlreadyCancelledException
                || exception instanceof RsvpDeadlinePassedException) {
            return Status.FAILED_PRECONDITION.withDescription(exception.getMessage()).asRuntimeException();
        }
        if (exception instanceof InvalidUserIdentityException) {
            return Status.UNAUTHENTICATED.withDescription("Invalid user identity").asRuntimeException();
        }
        if (exception instanceof GroupMembershipVerificationUnavailableException) {
            return Status.UNAVAILABLE.withDescription("Group membership service unavailable").asRuntimeException();
        }
        return Status.INTERNAL.withDescription("Internal event service error").asRuntimeException();
    }
}
