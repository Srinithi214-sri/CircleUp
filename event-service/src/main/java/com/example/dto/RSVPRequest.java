package com.example.dto;

import com.example.entity.RsvpStatus;
import jakarta.validation.constraints.NotNull;

public record RSVPRequest(@NotNull(message = "RSVP status is required") RsvpStatus status) {
}
