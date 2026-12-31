package com.example.chat.message;

import java.util.Map;
import java.util.UUID;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/**
 * Request payload for publishing a structured group activity message (expense, settlement, or event)
 * after the owning microservice has persisted the record. Sender identity comes from the JWT.
 */
public record ActivityMessageRequest(
        @NotNull(message = "Activity type is required")
        MessageType type,
        @NotNull(message = "referenceId is required")
        UUID referenceId,
        @NotBlank(message = "content is required")
        @Size(max = 1000, message = "content is too long")
        String content,
        Map<String, Object> metadata) {
}
