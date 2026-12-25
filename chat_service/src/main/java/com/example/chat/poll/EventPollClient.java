package com.example.chat.poll;

import java.util.Collection;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/** Talks to event-service, which remains the source of truth for EventRsvp votes. */
public interface EventPollClient {
    PollSummaryData submitVote(UUID eventId, String status, String accessToken);

    Map<UUID, PollSummaryData> getPollSummaries(Collection<UUID> eventIds, String accessToken);

    Optional<PollSummaryData> getEventPollDetails(UUID eventId, String accessToken);
}
