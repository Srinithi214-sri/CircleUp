package com.example.chat.message;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.example.chat.attachment.AttachmentResponse;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;

public record MessageResponse(
        Long id,
        UUID groupId,
        UUID senderId,
        String senderUsername,
        MessageType messageType,
        String content,
        Instant createdAt,
        PollDetailsResponse poll,
        UUID referenceId,
        Map<String, Object> metadata,
        String clientMessageId,
        Long replyToMessageId,
        ReplyPreview replyTo,
        Instant editedAt,
        Instant deletedAt,
        boolean deleted,
        List<AttachmentResponse> attachments) {

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final TypeReference<Map<String, Object>> MAP_TYPE = new TypeReference<>() {};

    /** Backward-compatible 8-argument constructor for existing tests and callers. */
    public MessageResponse(Long id, UUID groupId, UUID senderId, String senderUsername,
                           MessageType messageType, String content, Instant createdAt,
                           PollDetailsResponse poll) {
        this(id, groupId, senderId, senderUsername, messageType, content, createdAt, poll,
                null, null, null, null, null, null, null, false, List.of());
    }

    /** Backward-compatible 10-argument constructor. */
    public MessageResponse(Long id, UUID groupId, UUID senderId, String senderUsername,
                           MessageType messageType, String content, Instant createdAt,
                           PollDetailsResponse poll, UUID referenceId, Map<String, Object> metadata) {
        this(id, groupId, senderId, senderUsername, messageType, content, createdAt, poll,
                referenceId, metadata, null, null, null, null, null, false, List.of());
    }

    public static MessageResponse from(ChatMessage message) {
        return from(message, null, null, List.of());
    }

    public static MessageResponse from(ChatMessage message, PollDetailsResponse poll) {
        return from(message, poll, null, List.of());
    }

    public static MessageResponse from(ChatMessage message, PollDetailsResponse poll,
                                       ReplyPreview replyTo, List<AttachmentResponse> attachments) {
        boolean isDeleted = message.isDeleted();
        String visibleContent = isDeleted ? ChatMessage.TOMBSTONE_TEXT : message.getContent();
        Map<String, Object> visibleMetadata = isDeleted ? null : parseMetadata(message.getMetadata());
        List<AttachmentResponse> visibleAttachments = isDeleted
                ? List.of()
                : (attachments == null ? List.of() : List.copyOf(attachments));
        return new MessageResponse(
                message.getId(),
                message.getGroupId(),
                message.getSenderId(),
                message.getSenderUsername(),
                message.getMessageType(),
                visibleContent,
                message.getCreatedAt(),
                isDeleted ? null : poll,
                message.getReferenceId(),
                visibleMetadata,
                message.getClientMessageId(),
                message.getReplyToMessageId(),
                replyTo,
                message.getEditedAt(),
                message.getDeletedAt(),
                isDeleted,
                visibleAttachments);
    }

    public MessageResponse withoutMyVote() {
        return poll == null ? this : new MessageResponse(id, groupId, senderId, senderUsername,
                messageType, content, createdAt, poll.withoutMyVote(), referenceId, metadata,
                clientMessageId, replyToMessageId, replyTo, editedAt, deletedAt, deleted, attachments);
    }

    public MessageResponse withPoll(PollDetailsResponse updatedPoll) {
        return new MessageResponse(id, groupId, senderId, senderUsername,
                messageType, content, createdAt, updatedPoll, referenceId, metadata,
                clientMessageId, replyToMessageId, replyTo, editedAt, deletedAt, deleted, attachments);
    }

    public MessageResponse withReplyTo(ReplyPreview preview) {
        return new MessageResponse(id, groupId, senderId, senderUsername,
                messageType, content, createdAt, poll, referenceId, metadata,
                clientMessageId, replyToMessageId, preview, editedAt, deletedAt, deleted, attachments);
    }

    public MessageResponse withAttachments(List<AttachmentResponse> updatedAttachments) {
        return new MessageResponse(id, groupId, senderId, senderUsername,
                messageType, content, createdAt, poll, referenceId, metadata,
                clientMessageId, replyToMessageId, replyTo, editedAt, deletedAt, deleted,
                deleted ? List.of() : (updatedAttachments == null ? List.of() : List.copyOf(updatedAttachments)));
    }

    public MessageResponse withSenderUsername(String username) {
        return new MessageResponse(id, groupId, senderId, username,
                messageType, content, createdAt, poll, referenceId, metadata,
                clientMessageId, replyToMessageId, replyTo, editedAt, deletedAt, deleted, attachments);
    }

    private static Map<String, Object> parseMetadata(String json) {
        if (json == null || json.isBlank()) {
            return null;
        }
        try {
            return MAPPER.readValue(json, MAP_TYPE);
        } catch (Exception ignored) {
            return null;
        }
    }
}
