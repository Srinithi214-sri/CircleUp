package com.example.service;

import com.example.circleup.grpc.NotificationSenderGrpc;
import com.example.circleup.grpc.NotificationType;
import com.example.circleup.grpc.SendNotificationRequest;
import com.example.entity.Event;
import com.example.security.CurrentUserProvider;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.Locale;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.grpc.client.ImportGrpcClients;
import org.springframework.grpc.client.interceptor.security.BearerTokenAuthenticationInterceptor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * Tells the other members of a circle about a new, cancelled or deleted event, through notification-service
 * (gRPC SendNotification, see notification.proto). The caller's token goes with the call:
 * notification-service refuses calls without it, skips the caller and checks they are a member.
 *
 * <p>Sent only after the transaction commits, so a failed save never notifies anyone. A failed
 * notification never fails the request: the event is already saved, and the failure is logged.
 */
@Component
@ImportGrpcClients(target = "notifications", types = NotificationSenderGrpc.NotificationSenderBlockingStub.class)
public class EventNotifier {
    private static final Logger log = LoggerFactory.getLogger(EventNotifier.class);
    private static final DateTimeFormatter WHEN =
            DateTimeFormatter.ofPattern("d MMM, HH:mm", Locale.ENGLISH).withZone(ZoneOffset.UTC);

    private final NotificationSenderGrpc.NotificationSenderBlockingStub notifications;
    private final CurrentUserProvider currentUserProvider;

    public EventNotifier(NotificationSenderGrpc.NotificationSenderBlockingStub notifications,
                         CurrentUserProvider currentUserProvider) {
        this.notifications = notifications;
        this.currentUserProvider = currentUserProvider;
    }

    /** "New event: CircleUp meetup (28 Dec, 18:00)" */
    public void eventCreatedAfterCommit(Event event) {
        notifyAfterCommit(event, "New event: ");
    }

    /** "Event cancelled: CircleUp meetup (28 Dec, 18:00)" */
    public void eventCancelledAfterCommit(Event event) {
        notifyAfterCommit(event, "Event cancelled: ");
    }

    /** "Event deleted: CircleUp meetup (28 Dec, 18:00)" */
    public void eventDeletedAfterCommit(Event event) {
        notifyAfterCommit(event, "Event deleted: ");
    }

    // The message is worked out now, while the event is at hand; it is only sent after the commit
    private void notifyAfterCommit(Event event, String prefix) {
        UUID groupId = event.getGroupId();
        UUID eventId = event.getEventId();
        String message = prefix + event.getTitle().strip() + " (" + WHEN.format(event.getStartDateTime()) + ")";
        Runnable send = () -> send(groupId, eventId, message);
        if (!TransactionSynchronizationManager.isSynchronizationActive()) {
            send.run();
            return;
        }
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCommit() {
                send.run();
            }
        });
    }

    void send(UUID groupId, UUID eventId, String message) {
        try {
            SendNotificationRequest request = SendNotificationRequest.newBuilder()
                    .setGroupId(groupId.toString())
                    .setType(NotificationType.EVENT)
                    .setMessage(message)
                    .setReferenceId(eventId.toString())
                    .build();
            notifications.withDeadlineAfter(2, TimeUnit.SECONDS)
                    .withInterceptors(new BearerTokenAuthenticationInterceptor(currentUserProvider::currentToken))
                    .sendNotification(request);
        } catch (RuntimeException e) {
            log.warn("Event notification failed for event {}: {}", eventId, e.toString());
        }
    }
}
