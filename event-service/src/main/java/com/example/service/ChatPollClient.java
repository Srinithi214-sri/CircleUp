package com.example.service;

import com.example.dto.RSVPSummaryResponse;
import com.example.entity.Event;
import java.util.UUID;

public interface ChatPollClient {
    void createEventPoll(EventPollPayload payload);

    void notifyPollUpdated(EventPollUpdatePayload payload);

    record EventPollPayload(
            UUID eventId,
            UUID groupId,
            UUID creatorId,
            String creatorName,
            String title,
            String description,
            String location,
            String startDateTime,
            String endDateTime,
            String eventStatus,
            RSVPSummaryResponse counts) {

        public static EventPollPayload from(Event event, String creatorName, RSVPSummaryResponse counts) {
            return new EventPollPayload(
                    event.getEventId(),
                    event.getGroupId(),
                    event.getCreatedBy(),
                    creatorName != null ? creatorName : "",
                    event.getTitle(),
                    event.getDescription() != null ? event.getDescription() : "",
                    event.getLocation(),
                    event.getStartDateTime().toString(),
                    event.getEndDateTime().toString(),
                    event.getStatus().name(),
                    counts);
        }
    }

    record EventPollUpdatePayload(
            UUID eventId,
            UUID groupId,
            String eventStatus,
            RSVPSummaryResponse counts,
            String title,
            String location,
            String startDateTime,
            String endDateTime) {

        public static EventPollUpdatePayload from(Event event, RSVPSummaryResponse counts) {
            return new EventPollUpdatePayload(
                    event.getEventId(),
                    event.getGroupId(),
                    event.getStatus().name(),
                    counts,
                    event.getTitle(),
                    event.getLocation(),
                    event.getStartDateTime().toString(),
                    event.getEndDateTime().toString());
        }
    }
}
