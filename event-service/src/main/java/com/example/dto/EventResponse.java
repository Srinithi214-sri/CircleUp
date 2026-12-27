package com.example.dto;

import com.example.entity.EventStatus;
import java.time.Instant;
import java.util.UUID;

public record EventResponse(UUID eventId, UUID groupId, UUID createdBy, String title,
                            String description, String location, Instant startDateTime,
                            Instant endDateTime, EventStatus status,
                            Instant createdAt, Instant updatedAt) {
}
