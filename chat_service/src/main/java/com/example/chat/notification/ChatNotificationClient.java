package com.example.chat.notification;

import java.util.Collection;
import java.util.UUID;

/** Sends chat message notifications to notification-service for members not actively viewing the group. */
public interface ChatNotificationClient {
    void notifyChatMessage(UUID groupId,
                           String senderName,
                           String preview,
                           Collection<UUID> recipientIds,
                           String accessToken);
}
