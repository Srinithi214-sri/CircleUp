package com.example.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

import com.example.chat.grpc.ChatPollServiceGrpc;
import com.example.chat.grpc.CreateEventPollReply;
import com.example.chat.grpc.CreateEventPollRequest;
import com.example.chat.grpc.NotifyPollUpdatedReply;
import com.example.chat.grpc.NotifyPollUpdatedRequest;
import com.example.dto.RSVPSummaryResponse;
import com.example.service.ChatPollClient.EventPollPayload;
import com.example.service.ChatPollClient.EventPollUpdatePayload;
import io.grpc.ManagedChannel;
import io.grpc.Metadata;
import io.grpc.Server;
import io.grpc.ServerCall;
import io.grpc.ServerCallHandler;
import io.grpc.ServerInterceptor;
import io.grpc.ServerInterceptors;
import io.grpc.inprocess.InProcessChannelBuilder;
import io.grpc.inprocess.InProcessServerBuilder;
import io.grpc.stub.StreamObserver;
import java.time.Duration;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;

class GrpcChatPollClientTest {

    @Test
    void sendsInternalTokenHeaderAndPayloadToChatPollService() throws Exception {
        String serverName = InProcessServerBuilder.generateName();
        AtomicReference<String> seenToken = new AtomicReference<>();
        AtomicReference<CreateEventPollRequest> seenCreate = new AtomicReference<>();
        AtomicReference<NotifyPollUpdatedRequest> seenUpdate = new AtomicReference<>();

        ServerInterceptor captureToken = new ServerInterceptor() {
            @Override
            public <ReqT, RespT> ServerCall.Listener<ReqT> interceptCall(
                    ServerCall<ReqT, RespT> call, Metadata headers, ServerCallHandler<ReqT, RespT> next) {
                seenToken.set(headers.get(GrpcChatPollClient.INTERNAL_TOKEN_HEADER));
                return next.startCall(call, headers);
            }
        };

        ChatPollServiceGrpc.ChatPollServiceImplBase fakeChat = new ChatPollServiceGrpc.ChatPollServiceImplBase() {
            @Override
            public void createEventPoll(CreateEventPollRequest request,
                                        StreamObserver<CreateEventPollReply> responseObserver) {
                seenCreate.set(request);
                responseObserver.onNext(CreateEventPollReply.newBuilder().setMessageId(10L).build());
                responseObserver.onCompleted();
            }

            @Override
            public void notifyPollUpdated(NotifyPollUpdatedRequest request,
                                          StreamObserver<NotifyPollUpdatedReply> responseObserver) {
                seenUpdate.set(request);
                responseObserver.onNext(NotifyPollUpdatedReply.newBuilder().setBroadcasted(true).build());
                responseObserver.onCompleted();
            }
        };

        Server server = InProcessServerBuilder.forName(serverName)
                .directExecutor()
                .addService(ServerInterceptors.intercept(fakeChat, captureToken))
                .build()
                .start();
        ManagedChannel channel = InProcessChannelBuilder.forName(serverName).directExecutor().build();
        try {
            GrpcChatPollClient client = new GrpcChatPollClient(
                    ChatPollServiceGrpc.newBlockingStub(channel), "test-internal-secret", Duration.ofSeconds(2));
            UUID eventId = UUID.randomUUID();
            UUID groupId = UUID.randomUUID();
            UUID creatorId = UUID.randomUUID();

            client.createEventPoll(new EventPollPayload(
                    eventId, groupId, creatorId, "Alice", "Cricket", "Friendly", "Ground",
                    "2027-01-10T10:00:00Z", "2027-01-10T12:00:00Z", "SCHEDULED",
                    new RSVPSummaryResponse(1, 0, 0, 1)));

            assertEquals("test-internal-secret", seenToken.get());
            assertNotNull(seenCreate.get());
            assertEquals(eventId.toString(), seenCreate.get().getEventId());
            assertEquals("Cricket", seenCreate.get().getTitle());
            assertEquals(1, seenCreate.get().getCounts().getYesCount());

            client.notifyPollUpdated(new EventPollUpdatePayload(
                    eventId, groupId, "CANCELLED", new RSVPSummaryResponse(1, 2, 0, 3),
                    "Cricket", "Ground", "2027-01-10T10:00:00Z", "2027-01-10T12:00:00Z"));

            assertEquals("test-internal-secret", seenToken.get());
            assertNotNull(seenUpdate.get());
            assertEquals("CANCELLED", seenUpdate.get().getEventStatus());
            assertEquals(3, seenUpdate.get().getCounts().getTotalCount());
        } finally {
            channel.shutdownNow();
            server.shutdownNow();
        }
    }
}
