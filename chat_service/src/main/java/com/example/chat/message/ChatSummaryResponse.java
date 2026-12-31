package com.example.chat.message;

import java.util.UUID;

/** Latest message preview and caller-specific unread count for one group in the sidebar. */
public record ChatSummaryResponse(
        UUID groupId,
        MessageResponse lastMessage,
        long unreadCount,
        long lastReadMessageId) {

    public ChatSummaryResponse(UUID groupId, MessageResponse lastMessage) {
        this(groupId, lastMessage, 0L, 0L);
    }
}
