package com.example.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.PrePersist;
import jakarta.persistence.PreUpdate;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

@Entity
@Table(name = "event_scheduled_jobs", indexes = {
        @Index(name = "idx_event_scheduled_jobs_due", columnList = "status, next_attempt_at"),
        @Index(name = "idx_event_scheduled_jobs_event_status", columnList = "event_id, status"),
        @Index(name = "idx_event_scheduled_jobs_locked_until", columnList = "status, locked_until")
})
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class EventScheduledJob {
    public static final String TYPE_EVENT_REMINDER = "EVENT_REMINDER";

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    @Column(name = "job_id")
    private UUID jobId;

    @Column(name = "event_id", nullable = false, updatable = false)
    private UUID eventId;

    @Column(name = "group_id", nullable = false, updatable = false)
    private UUID groupId;

    @Column(name = "job_type", nullable = false, length = 32, updatable = false)
    private String jobType;

    @Column(name = "idempotency_key", nullable = false, unique = true, length = 200, updatable = false)
    private String idempotencyKey;

    @Column(name = "minutes_before", nullable = false, updatable = false)
    private int minutesBefore;

    @Column(name = "scheduled_for", nullable = false)
    private Instant scheduledFor;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private JobStatus status;

    @Column(nullable = false)
    private int attempts;

    @Column(name = "max_attempts", nullable = false)
    private int maxAttempts;

    @Column(name = "next_attempt_at", nullable = false)
    private Instant nextAttemptAt;

    @Column(name = "locked_by", length = 100)
    private String lockedBy;

    @Column(name = "locked_until")
    private Instant lockedUntil;

    @Column(name = "last_error", length = 500)
    private String lastError;

    @Column(name = "payload_json", columnDefinition = "text")
    private String payloadJson;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    public static EventScheduledJob reminder(UUID eventId, UUID groupId, int minutesBefore,
                                             Instant scheduledFor, String idempotencyKey,
                                             String payloadJson, int maxAttempts) {
        EventScheduledJob job = new EventScheduledJob();
        job.eventId = eventId;
        job.groupId = groupId;
        job.jobType = TYPE_EVENT_REMINDER;
        job.idempotencyKey = idempotencyKey;
        job.minutesBefore = minutesBefore;
        job.scheduledFor = scheduledFor;
        job.nextAttemptAt = scheduledFor;
        job.status = JobStatus.PENDING;
        job.attempts = 0;
        job.maxAttempts = Math.max(1, maxAttempts);
        job.payloadJson = payloadJson;
        return job;
    }

    public void markRunning(String workerId, Instant lockedUntil, Instant now) {
        this.status = JobStatus.RUNNING;
        this.lockedBy = workerId;
        this.lockedUntil = lockedUntil;
        this.attempts += 1;
        this.updatedAt = now;
    }

    public void markSent(Instant now) {
        this.status = JobStatus.SENT;
        this.lockedBy = null;
        this.lockedUntil = null;
        this.lastError = null;
        this.updatedAt = now;
    }

    public void markCancelled(Instant now) {
        this.status = JobStatus.CANCELLED;
        this.lockedBy = null;
        this.lockedUntil = null;
        this.updatedAt = now;
    }

    public void markRetryOrFailed(String error, Instant nextAttemptAt, Instant now) {
        this.lockedBy = null;
        this.lockedUntil = null;
        this.lastError = error == null ? null : (error.length() > 500 ? error.substring(0, 500) : error);
        if (this.attempts >= this.maxAttempts) {
            this.status = JobStatus.FAILED;
        } else {
            this.status = JobStatus.PENDING;
            this.nextAttemptAt = nextAttemptAt;
        }
        this.updatedAt = now;
    }

    @PrePersist
    void onCreate() {
        Instant now = Instant.now();
        this.createdAt = now;
        this.updatedAt = now;
        if (this.status == null) {
            this.status = JobStatus.PENDING;
        }
    }

    @PreUpdate
    void onUpdate() {
        this.updatedAt = Instant.now();
    }
}
