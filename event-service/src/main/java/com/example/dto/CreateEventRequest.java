package com.example.dto;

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
public class CreateEventRequest {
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

    /** IANA time zone ID (e.g. Asia/Kolkata, America/New_York). Defaults to UTC. */
    @Size(max = 64, message = "Time zone must be at most 64 characters")
    private String timeZone;

    /** Optional RSVP closing timestamp (must be at or before startDateTime). */
    private Instant rsvpDeadline;

    /** Optional recurrence rule (NONE, DAILY, WEEKLY, MONTHLY). */
    private RecurrenceRule recurrenceRule;

    /** Optional maximum number of occurrences (1..52) for recurring events. */
    private Integer recurrenceCount;

    /** Reminder offsets in minutes before start (defaults to [60, 1440]). */
    @Size(max = 5, message = "At most 5 reminders can be configured")
    private List<Integer> reminderOffsetsMinutes;
}
