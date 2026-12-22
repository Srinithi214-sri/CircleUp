package com.example.dto;

import com.example.entity.EventStatus;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.time.LocalDateTime;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

@Getter
@Setter
@NoArgsConstructor
public class EventRequest {
    @NotBlank(message = "Title cannot be blank")
    @Size(max = 200, message = "Title must be at most 200 characters")
    private String title;
    @Size(max = 5000, message = "Description must be at most 5000 characters")
    private String description;
    @NotBlank(message = "Location cannot be blank")
    @Size(max = 255, message = "Location must be at most 255 characters")
    private String location;
    @NotNull(message = "Start date and time are required")
    private LocalDateTime startDateTime;
    @NotNull(message = "End date and time are required")
    private LocalDateTime endDateTime;
    private EventStatus status;
}
