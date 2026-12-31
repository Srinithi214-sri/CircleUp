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
import jakarta.persistence.UniqueConstraint;
import java.time.Instant;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

@Entity
@Table(name = "event_reminder_deliveries",
        uniqueConstraints = @UniqueConstraint(name = "uk_event_reminder_deliveries_job_user",
                columnNames = {"job_id", "user_id"}),
        indexes = {
                @Index(name = "idx_event_reminder_deliveries_job_status", columnList = "job_id, status")
        })
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class EventReminderDelivery {
    public enum DeliveryStatus {
        PENDING,
        SENT,
        FAILED
    }

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    @Column(name = "delivery_id")
    private UUID deliveryId;

    @Column(name = "job_id", nullable = false, updatable = false)
    private UUID jobId;

    @Column(name = "event_id", nullable = false, updatable = false)
    private UUID eventId;

    @Column(name = "user_id", nullable = false, updatable = false)
    private UUID userId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private DeliveryStatus status;

    @Column(nullable = false)
    private int attempts;

    @Column(name = "last_error", length = 500)
    private String lastError;

    @Column(name = "sent_at")
    private Instant sentAt;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    public static EventReminderDelivery pending(UUID jobId, UUID eventId, UUID userId) {
        EventReminderDelivery d = new EventReminderDelivery();
        d.jobId = jobId;
        d.eventId = eventId;
        d.userId = userId;
        d.status = DeliveryStatus.PENDING;
        d.attempts = 0;
        return d;
    }

    public boolean isSent() {
        return status == DeliveryStatus.SENT;
    }

    public void markSent(Instant now) {
        this.status = DeliveryStatus.SENT;
        this.attempts += 1;
        this.sentAt = now;
        this.lastError = null;
        this.updatedAt = now;
    }

    public void markFailed(String error, Instant now) {
        this.status = DeliveryStatus.FAILED;
        this.attempts += 1;
        this.lastError = error == null ? null : (error.length() > 500 ? error.substring(0, 500) : error);
        this.updatedAt = now;
    }

    @PrePersist
    void onCreate() {
        Instant now = Instant.now();
        this.createdAt = now;
        this.updatedAt = now;
        if (this.status == null) {
            this.status = DeliveryStatus.PENDING;
        }
    }

    @PreUpdate
    void onUpdate() {
        this.updatedAt = Instant.now();
    }
}
