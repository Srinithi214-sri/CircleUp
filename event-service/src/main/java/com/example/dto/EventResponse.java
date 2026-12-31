package com.example.dto;

import com.example.entity.EventStatus;
import com.example.entity.RecurrenceRule;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

public record EventResponse(UUID eventId, UUID groupId, UUID createdBy, String title,
                            String description, String location, Instant startDateTime,
                            Instant endDateTime, EventStatus status,
                            Instant createdAt, Instant updatedAt,
                            String timeZone, Instant rsvpDeadline,
                            RecurrenceRule recurrenceRule, Integer recurrenceCount,
                            List<Integer> reminderOffsetsMinutes) {

    /** Backward-compatible 11-argument constructor for existing tests and callers. */
    public EventResponse(UUID eventId, UUID groupId, UUID createdBy, String title,
                         String description, String location, Instant startDateTime,
                         Instant endDateTime, EventStatus status,
                         Instant createdAt, Instant updatedAt) {
        this(eventId, groupId, createdBy, title, description, location, startDateTime,
                endDateTime, status, createdAt, updatedAt,
                "UTC", null, RecurrenceRule.NONE, null, List.of(60, 1440));
    }
}
