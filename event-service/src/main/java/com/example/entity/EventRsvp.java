package com.example.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.PrePersist;
import jakarta.persistence.PreUpdate;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import java.time.Instant;
import java.util.UUID;
import lombok.AllArgsConstructor;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Entity
@Table(name = "event_rsvps",
        uniqueConstraints = @UniqueConstraint(
                name = "uk_event_rsvps_event_user", columnNames = {"event_id", "user_id"}),
        indexes = @Index(name = "idx_event_rsvps_event_status", columnList = "event_id, status"))
public class EventRsvp {
    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID rsvpId;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "event_id", nullable = false)
    private Event event;

    @Column(name = "user_id", nullable = false)
    private UUID userId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private RsvpStatus status;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    @PrePersist
    void createTimestamps() {
        createdAt = Instant.now();
        updatedAt = createdAt;
    }

    @PreUpdate
    void updateTimestamp() {
        updatedAt = Instant.now();
    }

    public static EventRsvp create(Event event, UUID userId, RsvpStatus status) {
        EventRsvp rsvp = new EventRsvp();
        rsvp.event = event;
        rsvp.userId = userId;
        rsvp.status = status;
        return rsvp;
    }

    public void changeStatus(RsvpStatus status) {
        this.status = status;
        this.updatedAt = Instant.now();
    }
}
