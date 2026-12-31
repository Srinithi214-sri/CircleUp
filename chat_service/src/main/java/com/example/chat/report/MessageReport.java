package com.example.chat.report;

import java.time.Instant;
import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.PrePersist;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;

@Entity
@Table(name = "message_reports",
        uniqueConstraints = @UniqueConstraint(name = "uk_message_reports_message_reporter",
                columnNames = {"message_id", "reporter_id"}),
        indexes = {
                @Index(name = "idx_message_reports_status_created", columnList = "status, created_at"),
                @Index(name = "idx_message_reports_group_reporter", columnList = "group_id, reporter_id")
        })
public class MessageReport {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "message_id", nullable = false, updatable = false)
    private Long messageId;

    @Column(name = "group_id", nullable = false, updatable = false)
    private UUID groupId;

    @Column(name = "reporter_id", nullable = false, updatable = false)
    private UUID reporterId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 40, updatable = false)
    private ReportReason reason;

    @Column(length = 1000, updatable = false)
    private String details;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 24)
    private ReportStatus status;

    @Column(name = "reviewed_by")
    private UUID reviewedBy;

    @Column(name = "reviewed_at")
    private Instant reviewedAt;

    @Column(name = "resolution_note", length = 500)
    private String resolutionNote;

    @Column(name = "action_deleted_message", nullable = false)
    private boolean actionDeletedMessage;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    protected MessageReport() {
    }

    public MessageReport(Long messageId, UUID groupId, UUID reporterId,
                         ReportReason reason, String details, Instant createdAt) {
        this.messageId = messageId;
        this.groupId = groupId;
        this.reporterId = reporterId;
        this.reason = reason;
        this.details = details == null || details.isBlank() ? null : details.trim();
        this.status = ReportStatus.OPEN;
        this.actionDeletedMessage = false;
        this.createdAt = createdAt;
    }

    @PrePersist
    void ensureDefaults() {
        if (createdAt == null) {
            createdAt = Instant.now();
        }
        if (status == null) {
            status = ReportStatus.OPEN;
        }
    }

    public void review(ReportStatus newStatus, UUID moderatorId, String note,
                       boolean deletedMessage, Instant reviewedAt) {
        this.status = newStatus;
        this.reviewedBy = moderatorId;
        this.reviewedAt = reviewedAt;
        this.resolutionNote = note == null || note.isBlank() ? null : note.trim();
        this.actionDeletedMessage = deletedMessage;
    }

    public Long getId() { return id; }
    public Long getMessageId() { return messageId; }
    public UUID getGroupId() { return groupId; }
    public UUID getReporterId() { return reporterId; }
    public ReportReason getReason() { return reason; }
    public String getDetails() { return details; }
    public ReportStatus getStatus() { return status; }
    public UUID getReviewedBy() { return reviewedBy; }
    public Instant getReviewedAt() { return reviewedAt; }
    public String getResolutionNote() { return resolutionNote; }
    public boolean isActionDeletedMessage() { return actionDeletedMessage; }
    public Instant getCreatedAt() { return createdAt; }
}
