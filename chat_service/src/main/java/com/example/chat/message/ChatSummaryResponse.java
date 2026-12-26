package com.example.chat.message;

import java.util.UUID;

/** Latest message preview for one group shown in the chat sidebar. */
public record ChatSummaryResponse(UUID groupId, MessageResponse lastMessage) {
}
