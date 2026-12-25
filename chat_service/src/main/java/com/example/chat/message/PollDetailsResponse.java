package com.example.chat.message;

import java.util.UUID;

public record PollDetailsResponse(
        UUID eventId,
        String title,
        String description,
        String location,
        String startDateTime,
        String endDateTime,
        String eventStatus,
        PollCountsResponse counts,
        String myVote) {

    public PollDetailsResponse withoutMyVote() {
        return new PollDetailsResponse(eventId, title, description, location,
                startDateTime, endDateTime, eventStatus, counts, null);
    }

    public PollDetailsResponse withCountsAndVote(PollCountsResponse newCounts, String newMyVote) {
        return new PollDetailsResponse(eventId, title, description, location,
                startDateTime, endDateTime, eventStatus,
                newCounts != null ? newCounts : counts,
                newMyVote);
    }

    public PollDetailsResponse withStatusAndCountsAndVote(String newStatus, PollCountsResponse newCounts,
                                                          String newMyVote) {
        return new PollDetailsResponse(eventId, title, description, location,
                startDateTime, endDateTime,
                (newStatus != null && !newStatus.isBlank()) ? newStatus : eventStatus,
                newCounts != null ? newCounts : counts,
                newMyVote);
    }
}
