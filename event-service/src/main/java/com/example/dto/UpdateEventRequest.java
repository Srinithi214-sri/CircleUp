package com.example.dto;

import com.example.entity.EventStatus;
import com.example.entity.RecurrenceRule;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.time.Instant;
import java.util.List;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

@Getter
@Setter
@NoArgsConstructor
public class UpdateEventRequest {
    @NotBlank(message = "Title cannot be blank")
    @Size(max = 200, message = "Title must be at most 200 characters")
    private String title;

    @Size(max = 5000, message = "Description must be at most 5000 characters")
    private String description;

    @NotBlank(message = "Location cannot be blank")
    @Size(max = 255, message = "Location must be at most 255 characters")
    private String location;

    @NotNull(message = "Start date and time are required")
    private Instant startDateTime;

    @NotNull(message = "End date and time are required")
    private Instant endDateTime;

    private EventStatus status;

    @Size(max = 64, message = "Time zone must be at most 64 characters")
    private String timeZone;

    private Instant rsvpDeadline;

    private RecurrenceRule recurrenceRule;

    private Integer recurrenceCount;

    @Size(max = 5, message = "At most 5 reminders can be configured")
    private List<Integer> reminderOffsetsMinutes;
}
