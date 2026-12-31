package com.example.service;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.example.circleup.grpc.NotificationSenderGrpc;
import com.example.circleup.grpc.NotificationType;
import com.example.circleup.grpc.SendNotificationReply;
import com.example.circleup.grpc.SendNotificationRequest;
import com.example.entity.Event;
import com.example.security.CurrentUserProvider;
import io.grpc.ClientInterceptor;
import io.grpc.Grpc;
import io.grpc.InsecureChannelCredentials;
import io.grpc.InsecureServerCredentials;
import io.grpc.ManagedChannel;
import io.grpc.Metadata;
import io.grpc.Server;
import io.grpc.ServerCall;
import io.grpc.ServerCallHandler;
import io.grpc.ServerInterceptor;
import io.grpc.Status;
import io.grpc.stub.StreamObserver;
import java.time.Instant;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

@ExtendWith(MockitoExtension.class)
class EventNotifierTest {
    @Mock NotificationSenderGrpc.NotificationSenderBlockingStub notifications;
    @Mock CurrentUserProvider currentUserProvider;

    private final UUID groupId = UUID.randomUUID();
    private final UUID eventId = UUID.randomUUID();
    private EventNotifier notifier;

    @BeforeEach
    void setUp() {
        notifier = new EventNotifier(notifications, currentUserProvider);
        lenient().when(notifications.withDeadlineAfter(eq(2L), eq(TimeUnit.SECONDS))).thenReturn(notifications);
        lenient().when(notifications.withInterceptors(any(ClientInterceptor[].class))).thenReturn(notifications);
    }

    @AfterEach
    void endTransaction() {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.clearSynchronization();
        }
    }

    private Event meetup() {
        Event event = Event.create(groupId, UUID.randomUUID(), "  CircleUp meetup ", null, "Community Hall",
                Instant.parse("2026-12-28T18:00:00Z"), Instant.parse("2026-12-28T20:00:00Z"));
        ReflectionTestUtils.setField(event, "eventId", eventId);
        return event;
    }

    private SendNotificationRequest sent() {
        ArgumentCaptor<SendNotificationRequest> request = ArgumentCaptor.forClass(SendNotificationRequest.class);
        verify(notifications).sendNotification(request.capture());
        return request.getValue();
    }

    @Test
    void newEventNotifiesTheCircleWithALinkToTheEvent() {
        notifier.eventCreatedAfterCommit(meetup());

        SendNotificationRequest request = sent();
        assertEquals(groupId.toString(), request.getGroupId());
        assertEquals(NotificationType.EVENT, request.getType());
        assertEquals("New event: CircleUp meetup (28 Dec, 18:00 UTC)", request.getMessage());
        assertEquals(eventId.toString(), request.getReferenceId());
    }

    @Test
    void cancelledEventSaysSo() {
        notifier.eventCancelledAfterCommit(meetup());

        assertEquals("Event cancelled: CircleUp meetup (28 Dec, 18:00 UTC)", sent().getMessage());
    }

    @Test
    void deletedEventSaysSo() {
        notifier.eventDeletedAfterCommit(meetup());

        assertEquals("Event deleted: CircleUp meetup (28 Dec, 18:00 UTC)", sent().getMessage());
    }

    @Test
    void insideATransactionNothingIsSentUntilItCommits() {
        TransactionSynchronizationManager.initSynchronization();

        notifier.eventCreatedAfterCommit(meetup());
        verify(notifications, never()).sendNotification(any());

        TransactionSynchronizationManager.getSynchronizations().forEach(TransactionSynchronization::afterCommit);
        assertEquals("New event: CircleUp meetup (28 Dec, 18:00 UTC)", sent().getMessage());
    }

    @Test
    void aRolledBackTransactionSendsNothing() {
        TransactionSynchronizationManager.initSynchronization();

        notifier.eventCreatedAfterCommit(meetup());
        TransactionSynchronizationManager.getSynchronizations()
                .forEach(s -> s.afterCompletion(TransactionSynchronization.STATUS_ROLLED_BACK));

        verify(notifications, never()).sendNotification(any());
    }

    // Over a real connection: notification-service refuses a call that doesn't carry the user's token
    @Test
    void theCallersTokenGoesWithTheCall() throws Exception {
        AtomicReference<String> authorization = new AtomicReference<>();
        ServerInterceptor readHeader = new ServerInterceptor() {
            @Override
            public <Q, R> ServerCall.Listener<Q> interceptCall(ServerCall<Q, R> call, Metadata headers,
                                                               ServerCallHandler<Q, R> next) {
                authorization.set(headers.get(Metadata.Key.of("Authorization", Metadata.ASCII_STRING_MARSHALLER)));
                return next.startCall(call, headers);
            }
        };
        Server server = Grpc.newServerBuilderForPort(0, InsecureServerCredentials.create())
                .intercept(readHeader)
                .addService(new NotificationSenderGrpc.NotificationSenderImplBase() {
                    @Override
                    public void sendNotification(SendNotificationRequest request,
                                                 StreamObserver<SendNotificationReply> reply) {
                        reply.onNext(SendNotificationReply.getDefaultInstance());
                        reply.onCompleted();
                    }
                })
                .build().start();
        ManagedChannel channel = Grpc.newChannelBuilder("localhost:" + server.getPort(),
                InsecureChannelCredentials.create()).build();
        try {
            when(currentUserProvider.currentToken()).thenReturn("the-users-token");

            new EventNotifier(NotificationSenderGrpc.newBlockingStub(channel), currentUserProvider)
                    .eventCreatedAfterCommit(meetup());

            assertEquals("Bearer the-users-token", authorization.get());
        } finally {
            channel.shutdownNow();
            server.shutdownNow();
        }
    }

    @Test
    void aFailedNotificationNeverFailsTheRequest() {
        when(notifications.sendNotification(any())).thenThrow(Status.UNAVAILABLE.asRuntimeException());

        assertDoesNotThrow(() -> notifier.eventCreatedAfterCommit(meetup()));
    }

    @Test
    void attachesCallerBearerTokenBeforeAfterCommitRuns() {
        when(currentUserProvider.currentToken()).thenReturn("jwt-abc-123");

        TransactionSynchronizationManager.initSynchronization();
        notifier.eventCreatedAfterCommit(meetup());
        verify(notifications, never()).sendNotification(any());

        TransactionSynchronizationManager.getSynchronizations().forEach(TransactionSynchronization::afterCommit);
        verify(notifications).withInterceptors(any(ClientInterceptor[].class));
        assertEquals("New event: CircleUp meetup (28 Dec, 18:00 UTC)", sent().getMessage());
    }
}
