package com.example.chat.report;

import java.time.Instant;
import java.util.UUID;

public record MessageReportResponse(
        Long id,
        Long messageId,
        UUID groupId,
        UUID reporterId,
        ReportReason reason,
        String details,
        ReportStatus status,
        UUID reviewedBy,
        Instant reviewedAt,
        String resolutionNote,
        boolean actionDeletedMessage,
        Instant createdAt,
        String messagePreview,
        UUID messageSenderId,
        String messageSenderUsername) {

    public static MessageReportResponse from(MessageReport report) {
        return from(report, null, null, null);
    }

    public static MessageReportResponse from(MessageReport report, String messagePreview,
                                             UUID messageSenderId, String messageSenderUsername) {
        return new MessageReportResponse(
                report.getId(),
                report.getMessageId(),
                report.getGroupId(),
                report.getReporterId(),
                report.getReason(),
                report.getDetails(),
                report.getStatus(),
                report.getReviewedBy(),
                report.getReviewedAt(),
                report.getResolutionNote(),
                report.isActionDeletedMessage(),
                report.getCreatedAt(),
                messagePreview,
                messageSenderId,
                messageSenderUsername);
    }
}
