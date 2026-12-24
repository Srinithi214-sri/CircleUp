package com.example.chat.message;

import java.util.List;

/**
 * Cursor-paginated message list ordered oldest-first by server-generated sequence ID.
 * - oldestId: first message ID in this page (pass as beforeId to scroll older)
 * - newestId: last message ID in this page (pass as afterId on reconnect to fetch missed messages)
 */
public record MessagePageResponse(
        List<MessageResponse> messages,
        Long oldestId,
        Long newestId,
        int limit,
        boolean hasMore) {
}
