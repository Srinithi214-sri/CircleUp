package com.example.dto;

import com.example.entity.EventStatus;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import java.time.LocalDateTime;
import java.util.UUID;
import lombok.AllArgsConstructor;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
public class EventRequest {
    @NotNull(message = "groupId is required")
    private UUID groupId;

    @NotBlank(message = "title is required")
    private String title;

    private String description;

    @NotBlank(message = "place is required")
    private String place;

    @NotNull(message = "eventTime is required")
    private LocalDateTime eventTime;

    private EventStatus status;
}
