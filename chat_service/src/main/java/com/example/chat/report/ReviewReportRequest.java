package com.example.chat.report;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

public record ReviewReportRequest(
        @NotNull(message = "Target status is required")
        ReportStatus status,
        @Size(max = 500, message = "Resolution note cannot exceed 500 characters")
        String resolutionNote,
        Boolean deleteMessage) {
}
