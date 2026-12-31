package com.example.chat.message;

import java.time.Instant;
import java.util.UUID;

/** Broadcast payload for in-place message mutations (edit / soft delete). */
public record ChatMessageEvent(
        String type,
        UUID groupId,
        Long messageId,
        String content,
        Instant editedAt,
        Instant deletedAt,
        boolean deleted) {

    public static ChatMessageEvent edited(MessageResponse message) {
        return new ChatMessageEvent(
                "MESSAGE_EDITED",
                message.groupId(),
                message.id(),
                message.content(),
                message.editedAt(),
                message.deletedAt(),
                false);
    }

    public static ChatMessageEvent deleted(MessageResponse message) {
        return new ChatMessageEvent(
                "MESSAGE_DELETED",
                message.groupId(),
                message.id(),
                ChatMessage.TOMBSTONE_TEXT,
                message.editedAt(),
                message.deletedAt(),
                true);
    }
}
