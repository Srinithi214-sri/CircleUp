package com.example.service;

import com.example.circleup.grpc.NotificationSenderGrpc;
import com.example.circleup.grpc.NotificationType;
import com.example.circleup.grpc.SendNotificationRequest;
import com.example.entity.Event;
import com.example.security.CurrentUserProvider;
import io.grpc.Metadata;
import io.grpc.stub.MetadataUtils;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.grpc.client.ImportGrpcClients;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * Notifies other members of a circle about created, rescheduled, cancelled, or deleted events
 * through notification-service (gRPC SendNotification). Formats timestamps in the event's IANA
 * time zone and sends strictly after transaction commit.
 */
@Component
@ImportGrpcClients(target = "notifications", types = NotificationSenderGrpc.NotificationSenderBlockingStub.class)
public class EventNotifier {
    private static final Logger log = LoggerFactory.getLogger(EventNotifier.class);
    private static final Metadata.Key<String> AUTHORIZATION =
            Metadata.Key.of("Authorization", Metadata.ASCII_STRING_MARSHALLER);

    private final NotificationSenderGrpc.NotificationSenderBlockingStub notifications;
    private final CurrentUserProvider currentUserProvider;

    @Autowired
    public EventNotifier(NotificationSenderGrpc.NotificationSenderBlockingStub notifications,
                         @Autowired(required = false) CurrentUserProvider currentUserProvider) {
        this.notifications = notifications;
        this.currentUserProvider = currentUserProvider;
    }

    public EventNotifier(NotificationSenderGrpc.NotificationSenderBlockingStub notifications) {
        this(notifications, null);
    }

    public void eventCreatedAfterCommit(Event event) {
        notifyAfterCommit(event, "New event: " + event.getTitle().strip() + " (" + when(event) + ")");
    }

    public void eventRescheduledAfterCommit(Event event, String changeSummary) {
        String suffix = (changeSummary == null || changeSummary.isBlank())
                ? " — now " + when(event) + " at " + event.getLocation().strip()
                : " — " + changeSummary;
        notifyAfterCommit(event, "Event updated: " + event.getTitle().strip() + suffix);
    }

    public void eventCancelledAfterCommit(Event event) {
        notifyAfterCommit(event, "Event cancelled: " + event.getTitle().strip() + " (" + when(event) + ")");
    }

    public void eventDeletedAfterCommit(Event event) {
        notifyAfterCommit(event, "Event deleted: " + event.getTitle().strip() + " (" + when(event) + ")");
    }

    private static String when(Event event) {
        return EventTimeZoneSupport.formatInZone(event.getStartDateTime(), event.getTimeZone());
    }

    private void notifyAfterCommit(Event event, String message) {
        UUID groupId = event.getGroupId();
        UUID eventId = event.getEventId();
        String trimmed = message.length() > 500 ? message.substring(0, 499) + "…" : message;
        String bearerToken = currentTokenOrNull();
        Runnable send = () -> send(groupId, eventId, trimmed, bearerToken);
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
        send(groupId, eventId, message, currentTokenOrNull());
    }

    void send(UUID groupId, UUID eventId, String message, String bearerToken) {
        try {
            NotificationSenderGrpc.NotificationSenderBlockingStub stub =
                    notifications.withDeadlineAfter(2, TimeUnit.SECONDS);
            if (bearerToken != null && !bearerToken.isBlank()) {
                Metadata headers = new Metadata();
                headers.put(AUTHORIZATION, "Bearer " + bearerToken);
                stub = stub.withInterceptors(MetadataUtils.newAttachHeadersInterceptor(headers));
            }
            SendNotificationRequest request = SendNotificationRequest.newBuilder()
                    .setGroupId(groupId.toString())
                    .setType(NotificationType.EVENT)
                    .setMessage(message)
                    .setReferenceId(eventId.toString())
                    .build();
            stub.sendNotification(request);
        } catch (RuntimeException e) {
            log.warn("Event notification failed for event {}: {}", eventId, e.toString());
        }
    }

    private String currentTokenOrNull() {
        if (currentUserProvider == null) {
            return null;
        }
        try {
            return currentUserProvider.currentToken();
        } catch (RuntimeException e) {
            return null;
        }
    }
}
