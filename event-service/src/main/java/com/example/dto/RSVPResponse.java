package com.example.dto;

import com.example.entity.RsvpStatus;
import java.util.UUID;

public record RSVPResponse(UUID userId, RsvpStatus status) {
}
