package com.example.chat.message;

import java.util.List;
import java.util.UUID;

import jakarta.validation.constraints.Size;

/** The sender identity is intentionally absent; it always comes from the authenticated principal. */
public record MessageRequest(
        @Size(max = 5000, message = "Message content is too long")
        String content,
        Long replyToMessageId,
        @Size(max = 64, message = "clientMessageId is too long")
        String clientMessageId,
        @Size(max = 5, message = "A message can have at most 5 attachments")
        List<UUID> attachmentIds) {

    public MessageRequest(String content) {
        this(content, null, null, null);
    }
}
