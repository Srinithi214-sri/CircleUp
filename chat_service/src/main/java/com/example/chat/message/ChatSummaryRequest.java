package com.example.chat.message;

import java.util.List;
import java.util.UUID;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/** Request payload for fetching latest message previews across multiple groups. */
public record ChatSummaryRequest(
        @NotNull @Size(max = 50) List<UUID> groupIds) {
}
