package com.example.chat.message;

import java.time.Instant;
import java.util.UUID;

public record MessageResponse(
        Long id,
        UUID groupId,
        UUID senderId,
        String senderUsername,
        MessageType messageType,
        String content,
        Instant createdAt,
        PollDetailsResponse poll) {

    public static MessageResponse from(ChatMessage message) {
        return new MessageResponse(
                message.getId(),
                message.getGroupId(),
                message.getSenderId(),
                message.getSenderUsername(),
                message.getMessageType(),
                message.getContent(),
                message.getCreatedAt(),
                null);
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
                poll);
    }

    public MessageResponse withoutMyVote() {
        return poll == null ? this : new MessageResponse(id, groupId, senderId, senderUsername,
                messageType, content, createdAt, poll.withoutMyVote());
    }

    public MessageResponse withPoll(PollDetailsResponse updatedPoll) {
        return new MessageResponse(id, groupId, senderId, senderUsername,
                messageType, content, createdAt, updatedPoll);
    }

    public MessageResponse withSenderUsername(String username) {
        return new MessageResponse(id, groupId, senderId, username,
                messageType, content, createdAt, poll);
    }
}
