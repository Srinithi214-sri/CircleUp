package com.example.chat.receipt;

import java.time.Instant;
import java.util.UUID;

public record ReadStateResponse(
        UUID groupId,
        UUID userId,
        long lastDeliveredMessageId,
        long lastReadMessageId,
        Instant deliveredAt,
        Instant readAt) {

    public static ReadStateResponse from(ChatGroupReadState state) {
        return new ReadStateResponse(
                state.getGroupId(),
                state.getUserId(),
                state.getLastDeliveredMessageId(),
                state.getLastReadMessageId(),
                state.getDeliveredAt(),
                state.getReadAt());
    }
}
