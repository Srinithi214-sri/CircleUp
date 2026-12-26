package com.example.chat.poll;

import java.util.UUID;

import com.example.chat.message.PollCountsResponse;

public record PollSummaryData(
        UUID eventId,
        UUID groupId,
        String title,
        String location,
        String startDateTime,
        String endDateTime,
        String eventStatus,
        PollCountsResponse counts,
        String myVote) {
}
