package com.example.chat.message;

import java.util.UUID;

public record ReplyPreview(
        Long id,
        UUID senderId,
        String senderUsername,
        MessageType messageType,
        String contentPreview,
        boolean deleted) {

    private static final int MAX_PREVIEW_LENGTH = 140;

    public static ReplyPreview from(ChatMessage target) {
        if (target == null) {
            return null;
        }
        if (target.isDeleted()) {
            return new ReplyPreview(
                    target.getId(),
                    target.getSenderId(),
                    target.getSenderUsername(),
                    target.getMessageType(),
                    ChatMessage.TOMBSTONE_TEXT,
                    true);
        }
        String raw = target.getContent() == null ? "" : target.getContent().trim();
        String preview = raw.length() > MAX_PREVIEW_LENGTH
                ? raw.substring(0, MAX_PREVIEW_LENGTH - 1) + "…"
                : raw;
        return new ReplyPreview(
                target.getId(),
                target.getSenderId(),
                target.getSenderUsername(),
                target.getMessageType(),
                preview,
                false);
    }
}
