package com.example.chat.poll;

import java.util.UUID;

import org.springframework.grpc.server.service.GrpcService;

import com.example.chat.grpc.ChatPollServiceGrpc;
import com.example.chat.grpc.CreateEventPollReply;
import com.example.chat.grpc.CreateEventPollRequest;
import com.example.chat.grpc.NotifyPollUpdatedReply;
import com.example.chat.grpc.NotifyPollUpdatedRequest;
import com.example.chat.grpc.PollCounts;
import com.example.chat.message.PollCountsResponse;

import io.grpc.Status;
import io.grpc.stub.StreamObserver;

@GrpcService
public class ChatPollGrpcService extends ChatPollServiceGrpc.ChatPollServiceImplBase {
    private final EventPollService pollService;

    public ChatPollGrpcService(EventPollService pollService) {
        this.pollService = pollService;
    }

    @Override
    public void createEventPoll(CreateEventPollRequest request, StreamObserver<CreateEventPollReply> observer) {
        UUID eventId = parseUuid("event_id", request.getEventId());
        UUID groupId = parseUuid("group_id", request.getGroupId());
        UUID creatorId = parseUuid("creator_id", request.getCreatorId());
        if (request.getTitle().isBlank()) {
            throw Status.INVALID_ARGUMENT.withDescription("title must not be blank").asRuntimeException();
        }

        EventPollService.CreatePollResult result = pollService.createEventPoll(
                new EventPollService.CreatePollCommand(
                        eventId,
                        groupId,
                        creatorId,
                        request.getCreatorName(),
                        request.getTitle(),
                        request.getDescription(),
                        request.getLocation(),
                        request.getStartDateTime(),
                        request.getEndDateTime(),
                        request.getEventStatus(),
                        toCounts(request.hasCounts() ? request.getCounts() : null)));

        observer.onNext(CreateEventPollReply.newBuilder()
                .setMessageId(result.messageId())
                .setAlreadyExisted(result.alreadyExisted())
                .build());
        observer.onCompleted();
    }

    @Override
    public void notifyPollUpdated(NotifyPollUpdatedRequest request, StreamObserver<NotifyPollUpdatedReply> observer) {
        UUID eventId = parseUuid("event_id", request.getEventId());
        UUID groupId = request.getGroupId().isBlank() ? null : parseUuid("group_id", request.getGroupId());

        boolean broadcasted = pollService.notifyPollUpdated(new EventPollService.NotifyPollUpdatedCommand(
                eventId,
                groupId,
                request.getEventStatus(),
                toCounts(request.hasCounts() ? request.getCounts() : null),
                request.getTitle(),
                request.getLocation(),
                request.getStartDateTime(),
                request.getEndDateTime()));

        observer.onNext(NotifyPollUpdatedReply.newBuilder()
                .setBroadcasted(broadcasted)
                .build());
        observer.onCompleted();
    }

    private static PollCountsResponse toCounts(PollCounts counts) {
        if (counts == null) {
            return PollCountsResponse.empty();
        }
        return new PollCountsResponse(
                counts.getYesCount(),
                counts.getNoCount(),
                counts.getMaybeCount(),
                counts.getTotalCount());
    }

    private static UUID parseUuid(String field, String value) {
        try {
            return UUID.fromString(value);
        } catch (IllegalArgumentException exception) {
            throw Status.INVALID_ARGUMENT.withDescription(field + " must be a valid UUID").asRuntimeException();
        }
    }
}
