package com.example.dto;

import com.example.entity.EventStatus;
import java.time.LocalDateTime;
import java.util.UUID;
import lombok.AllArgsConstructor;
import lombok.Getter;

@Getter
@AllArgsConstructor
public class EventResponse {
    private UUID eventId;
    private UUID groupId;
    private String title;
    private String description;
    private String place;
    private LocalDateTime eventTime;
    private EventStatus status;
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;
}
