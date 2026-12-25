package com.example.service;

import com.example.chat.grpc.ChatPollServiceGrpc;
import com.example.chat.grpc.CreateEventPollRequest;
import com.example.chat.grpc.NotifyPollUpdatedRequest;
import com.example.chat.grpc.PollCounts;
import com.example.dto.RSVPSummaryResponse;
import io.grpc.Metadata;
import io.grpc.stub.MetadataUtils;
import java.time.Duration;
import java.util.concurrent.TimeUnit;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * Calls chat-service's internal ChatPollService gRPC server using x-internal-token.
 */
@Component
public class GrpcChatPollClient implements ChatPollClient {
    public static final Metadata.Key<String> INTERNAL_TOKEN_HEADER =
            Metadata.Key.of("x-internal-token", Metadata.ASCII_STRING_MARSHALLER);

    private final ChatPollServiceGrpc.ChatPollServiceBlockingStub baseStub;
    private final String internalToken;
    private final long deadlineMillis;

    public GrpcChatPollClient(ChatPollServiceGrpc.ChatPollServiceBlockingStub baseStub,
                              @Value("${chat.grpc.internal-token}") String internalToken,
                              @Value("${chat.grpc.deadline:2s}") Duration deadline) {
        this.baseStub = baseStub;
        this.internalToken = internalToken;
        this.deadlineMillis = deadline.toMillis();
    }

    @Override
    public void createEventPoll(EventPollPayload payload) {
        stubWithToken().createEventPoll(CreateEventPollRequest.newBuilder()
                .setEventId(payload.eventId().toString())
                .setGroupId(payload.groupId().toString())
                .setCreatorId(payload.creatorId().toString())
                .setCreatorName(payload.creatorName())
                .setTitle(payload.title())
                .setDescription(payload.description())
                .setLocation(payload.location())
                .setStartDateTime(payload.startDateTime())
                .setEndDateTime(payload.endDateTime())
                .setEventStatus(payload.eventStatus())
                .setCounts(toProtoCounts(payload.counts()))
                .build());
    }

    @Override
    public void notifyPollUpdated(EventPollUpdatePayload payload) {
        stubWithToken().notifyPollUpdated(NotifyPollUpdatedRequest.newBuilder()
                .setEventId(payload.eventId().toString())
                .setGroupId(payload.groupId().toString())
                .setEventStatus(payload.eventStatus())
                .setCounts(toProtoCounts(payload.counts()))
                .setTitle(payload.title())
                .setLocation(payload.location())
                .setStartDateTime(payload.startDateTime())
                .setEndDateTime(payload.endDateTime())
                .build());
    }

    private ChatPollServiceGrpc.ChatPollServiceBlockingStub stubWithToken() {
        Metadata headers = new Metadata();
        headers.put(INTERNAL_TOKEN_HEADER, internalToken);
        return baseStub.withDeadlineAfter(deadlineMillis, TimeUnit.MILLISECONDS)
                .withInterceptors(MetadataUtils.newAttachHeadersInterceptor(headers));
    }

    private static PollCounts toProtoCounts(RSVPSummaryResponse counts) {
        if (counts == null) {
            return PollCounts.getDefaultInstance();
        }
        return PollCounts.newBuilder()
                .setYesCount(counts.yesCount())
                .setNoCount(counts.noCount())
                .setMaybeCount(counts.maybeCount())
                .setTotalCount(counts.totalResponses())
                .build();
    }
}
