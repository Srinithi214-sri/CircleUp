package com.example.chat.poll;

import java.time.Duration;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.grpc.client.ImportGrpcClients;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

import com.example.chat.exception.ChatException;
import com.example.chat.message.PollCountsResponse;
import com.example.event.grpc.EventPollServiceGrpc;
import com.example.event.grpc.EventPollSummary;
import com.example.event.grpc.GetEventPollDetailsRequest;
import com.example.event.grpc.GetPollSummariesReply;
import com.example.event.grpc.GetPollSummariesRequest;
import com.example.event.grpc.SubmitVoteRequest;

import io.grpc.Metadata;
import io.grpc.Status;
import io.grpc.StatusRuntimeException;
import io.grpc.stub.MetadataUtils;

/** Calls event-service's EventPollService gRPC server, forwarding the user's Bearer JWT. */
@Component
@ImportGrpcClients(target = "events", types = EventPollServiceGrpc.EventPollServiceBlockingStub.class)
public class GrpcEventPollClient implements EventPollClient {
    private static final Logger log = LoggerFactory.getLogger(GrpcEventPollClient.class);

    private static final Metadata.Key<String> AUTHORIZATION =
            Metadata.Key.of("Authorization", Metadata.ASCII_STRING_MARSHALLER);

    private final EventPollServiceGrpc.EventPollServiceBlockingStub baseStub;
    private final long deadlineMillis;

    public GrpcEventPollClient(EventPollServiceGrpc.EventPollServiceBlockingStub baseStub,
                               @Value("${chat.grpc.deadline:2s}") Duration deadline) {
        this.baseStub = baseStub;
        this.deadlineMillis = deadline.toMillis();
    }

    @Override
    public PollSummaryData submitVote(UUID eventId, String status, String accessToken) {
        try {
            EventPollSummary reply = stubWithToken(accessToken)
                    .submitVote(SubmitVoteRequest.newBuilder()
                            .setEventId(eventId.toString())
                            .setStatus(status)
                            .build());
            return toSummaryData(reply);
        } catch (StatusRuntimeException exception) {
            throw translateGrpcError(exception, eventId);
        }
    }

    @Override
    public Map<UUID, PollSummaryData> getPollSummaries(Collection<UUID> eventIds, String accessToken) {
        if (eventIds == null || eventIds.isEmpty()) {
            return Map.of();
        }
        try {
            GetPollSummariesReply reply = stubWithToken(accessToken)
                    .getPollSummaries(GetPollSummariesRequest.newBuilder()
                            .addAllEventIds(eventIds.stream().map(UUID::toString).toList())
                            .build());
            Map<UUID, PollSummaryData> result = new LinkedHashMap<>();
            for (EventPollSummary summary : reply.getSummariesList()) {
                PollSummaryData data = toSummaryData(summary);
                result.put(data.eventId(), data);
            }
            return result;
        } catch (StatusRuntimeException exception) {
            log.warn("Could not fetch poll summaries from event-service ({}): {}",
                    exception.getStatus().getCode(), exception.getStatus().getDescription());
            return Map.of();
        }
    }

    @Override
    public Optional<PollSummaryData> getEventPollDetails(UUID eventId, String accessToken) {
        try {
            EventPollSummary reply = stubWithToken(accessToken)
                    .getEventPollDetails(GetEventPollDetailsRequest.newBuilder()
                            .setEventId(eventId.toString())
                            .build());
            return Optional.of(toSummaryData(reply));
        } catch (StatusRuntimeException exception) {
            log.warn("Could not fetch poll details for event {} from event-service: {}",
                    eventId, exception.getStatus().getCode());
            return Optional.empty();
        }
    }

    private EventPollServiceGrpc.EventPollServiceBlockingStub stubWithToken(String accessToken) {
        Metadata headers = new Metadata();
        headers.put(AUTHORIZATION, "Bearer " + accessToken);
        return baseStub.withDeadlineAfter(deadlineMillis, TimeUnit.MILLISECONDS)
                .withInterceptors(MetadataUtils.newAttachHeadersInterceptor(headers));
    }

    private static PollSummaryData toSummaryData(EventPollSummary summary) {
        String myVote = summary.getMyVote();
        return new PollSummaryData(
                UUID.fromString(summary.getEventId()),
                summary.getGroupId().isBlank() ? null : UUID.fromString(summary.getGroupId()),
                summary.getTitle(),
                summary.getLocation(),
                summary.getStartDateTime(),
                summary.getEndDateTime(),
                summary.getEventStatus(),
                new PollCountsResponse(
                        summary.getYesCount(),
                        summary.getNoCount(),
                        summary.getMaybeCount(),
                        summary.getTotalCount()),
                (myVote == null || myVote.isBlank()) ? null : myVote);
    }

    private static ChatException translateGrpcError(StatusRuntimeException exception, UUID eventId) {
        Status.Code code = exception.getStatus().getCode();
        String description = exception.getStatus().getDescription();
        return switch (code) {
            case NOT_FOUND -> new ChatException(HttpStatus.NOT_FOUND, "EVENT_NOT_FOUND",
                    description != null ? description : "Event not found: " + eventId, exception);
            case PERMISSION_DENIED -> new ChatException(HttpStatus.FORBIDDEN, "VOTE_NOT_ALLOWED",
                    description != null ? description : "You are not allowed to vote on this event", exception);
            case FAILED_PRECONDITION -> new ChatException(HttpStatus.CONFLICT, "EVENT_CANCELLED",
                    description != null ? description : "Cannot vote on a cancelled event", exception);
            case INVALID_ARGUMENT -> new ChatException(HttpStatus.BAD_REQUEST, "INVALID_VOTE",
                    description != null ? description : "Invalid vote request", exception);
            case UNAUTHENTICATED -> new ChatException(HttpStatus.UNAUTHORIZED, "UNAUTHENTICATED",
                    "Authentication is required to vote", exception);
            default -> new ChatException(HttpStatus.SERVICE_UNAVAILABLE, "EVENT_SERVICE_UNAVAILABLE",
                    "Event service is temporarily unavailable; please retry", exception);
        };
    }
}
