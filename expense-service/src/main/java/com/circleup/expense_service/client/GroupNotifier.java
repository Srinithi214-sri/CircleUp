package com.circleup.expense_service.client;

import java.util.concurrent.TimeUnit;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import com.example.circleup.grpc.NotificationSenderGrpc;
import com.example.circleup.grpc.NotificationType;
import com.example.circleup.grpc.SendNotificationRequest;

import io.grpc.StatusRuntimeException;

// Tells the group's other members about an expense, through notification-service's SendNotification
@Component
public class GroupNotifier {

    private static final Logger log = LoggerFactory.getLogger(GroupNotifier.class);

    // notification.proto allows at most 500 characters
    private static final int MAX_MESSAGE_LENGTH = 500;

    private final NotificationSenderGrpc.NotificationSenderBlockingStub notifications;

    public GroupNotifier(NotificationSenderGrpc.NotificationSenderBlockingStub notifications) {
        this.notifications = notifications;
    }

    // Best effort: the expense is already saved, so a failure here is logged and the request still succeeds.
    // notification-service sends it to every member except the current user (the token says who that is).
    public void notifyGroup(String groupId, String message, String expenseId) {
        SendNotificationRequest request = SendNotificationRequest.newBuilder()
                .setGroupId(groupId)
                .setType(NotificationType.EXPENSE)
                .setMessage(shorten(message))
                .setReferenceId(expenseId)
                .build();
        try {
            notifications.withDeadlineAfter(2, TimeUnit.SECONDS).sendNotification(request);
        } catch (StatusRuntimeException e) {
            log.warn("Could not notify group {} about expense {}: {}", groupId, expenseId, e.getStatus());
        }
    }

    private static String shorten(String message) {
        return message.length() <= MAX_MESSAGE_LENGTH ? message : message.substring(0, MAX_MESSAGE_LENGTH - 3) + "...";
    }
}
