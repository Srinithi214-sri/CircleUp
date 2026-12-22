package com.example.dto;

import com.example.entity.EventStatus;
import java.time.LocalDateTime;
import java.util.UUID;

public record EventResponse(UUID eventId, UUID groupId, UUID createdBy, String title,
                            String description, String location, LocalDateTime startDateTime,
                            LocalDateTime endDateTime, EventStatus status,
                            LocalDateTime createdAt, LocalDateTime updatedAt) {
}
