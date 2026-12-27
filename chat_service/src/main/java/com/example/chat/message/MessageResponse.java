package com.example.chat.message;

import java.time.Instant;
import java.util.Map;
import java.util.UUID;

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
        Map<String, Object> metadata) {

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final TypeReference<Map<String, Object>> MAP_TYPE = new TypeReference<>() {};

    /** Backward-compatible 8-argument constructor for existing tests and callers. */
    public MessageResponse(Long id, UUID groupId, UUID senderId, String senderUsername,
                           MessageType messageType, String content, Instant createdAt,
                           PollDetailsResponse poll) {
        this(id, groupId, senderId, senderUsername, messageType, content, createdAt, poll, null, null);
    }

    public static MessageResponse from(ChatMessage message) {
        return from(message, null);
    }

    public static MessageResponse from(ChatMessage message, PollDetailsResponse poll) {
        return new MessageResponse(
                message.getId(),
                message.getGroupId(),
                message.getSenderId(),
                message.getSenderUsername(),
                message.getMessageType(),
                message.getContent(),
                message.getCreatedAt(),
                poll,
                message.getReferenceId(),
                parseMetadata(message.getMetadata()));
    }

    public MessageResponse withoutMyVote() {
        return poll == null ? this : new MessageResponse(id, groupId, senderId, senderUsername,
                messageType, content, createdAt, poll.withoutMyVote(), referenceId, metadata);
    }

    public MessageResponse withPoll(PollDetailsResponse updatedPoll) {
        return new MessageResponse(id, groupId, senderId, senderUsername,
                messageType, content, createdAt, updatedPoll, referenceId, metadata);
    }

    public MessageResponse withSenderUsername(String username) {
        return new MessageResponse(id, groupId, senderId, username,
                messageType, content, createdAt, poll, referenceId, metadata);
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
