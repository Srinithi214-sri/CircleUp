package com.example.chat.poll;

import java.time.Instant;
import java.util.UUID;

import com.example.chat.message.PollCountsResponse;

/** Real-time WebSocket event broadcast to /topic/groups/{groupId} whenever poll votes or details change. */
public record PollBroadcastEvent(
        String type,
        UUID eventId,
        UUID groupId,
        Long messageId,
        String title,
        String location,
        String startDateTime,
        String endDateTime,
        String eventStatus,
        PollCountsResponse counts,
        Instant updatedAt) {

    public static PollBroadcastEvent updated(EventPoll poll, PollCountsResponse counts, Instant updatedAt) {
        return new PollBroadcastEvent(
                "POLL_UPDATED",
                poll.getEventId(),
                poll.getGroupId(),
                poll.getMessageId(),
                poll.getTitle(),
                poll.getLocation(),
                poll.getStartDateTime(),
                poll.getEndDateTime(),
                poll.getEventStatus(),
                counts,
                updatedAt);
    }
}
