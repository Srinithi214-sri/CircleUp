package com.example.circleup.dto;

import java.time.Instant;
import java.util.UUID;

import com.example.circleup.model.Notification;

//What the API sends back for one notification. The entity itself is never sent,
//so a new column only reaches the frontend if it is added here too.
//There is no recipientId: it is always the user who is asking.
public record NotificationResponse(
        UUID id,
        UUID senderId,
        UUID groupId,
        String type,
        String message,
        UUID referenceId,
        boolean read,
        Instant createdAt) {

    public static NotificationResponse from(Notification notification) {
        return new NotificationResponse(
                notification.getId(),
                notification.getSenderId(),
                notification.getGroupId(),
                notification.getType(),
                notification.getMessage(),
                notification.getReferenceId(),
                notification.isRead(),
                notification.getCreatedAt());
    }
}
