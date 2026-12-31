package com.example.chat.report;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/** Reporter identity always comes from the authenticated JWT, never from this payload. */
public record ReportMessageRequest(
        @NotNull(message = "Report reason is required")
        ReportReason reason,
        @Size(max = 1000, message = "Report details cannot exceed 1000 characters")
        String details) {
}
