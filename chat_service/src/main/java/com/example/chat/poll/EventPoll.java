package com.example.chat.poll;

import java.time.Instant;
import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.PrePersist;
import jakarta.persistence.Table;

/**
 * Display metadata for an event poll posted in a group chat.
 * Votes are intentionally NOT stored here: event-service's EventRsvp table is the source of truth.
 */
@Entity
@Table(name = "event_polls", indexes = {
        @Index(name = "idx_event_polls_group_id", columnList = "group_id")
})
public class EventPoll {

    @Id
    @Column(name = "event_id", nullable = false, updatable = false)
    private UUID eventId;

    @Column(name = "group_id", nullable = false, updatable = false)
    private UUID groupId;

    @Column(name = "message_id", nullable = false, unique = true, updatable = false)
    private Long messageId;

    @Column(nullable = false, length = 200)
    private String title;

    @Column(columnDefinition = "text")
    private String description;

    @Column(nullable = false, length = 255)
    private String location;

    @Column(name = "start_date_time", nullable = false, length = 64)
    private String startDateTime;

    @Column(name = "end_date_time", nullable = false, length = 64)
    private String endDateTime;

    @Column(name = "event_status", nullable = false, length = 20)
    private String eventStatus;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    protected EventPoll() {
    }

    public EventPoll(UUID eventId, UUID groupId, Long messageId, String title, String description,
                     String location, String startDateTime, String endDateTime, String eventStatus,
                     Instant createdAt) {
        this.eventId = eventId;
        this.groupId = groupId;
        this.messageId = messageId;
        this.title = title;
        this.description = description;
        this.location = location;
        this.startDateTime = startDateTime;
        this.endDateTime = endDateTime;
        this.eventStatus = (eventStatus == null || eventStatus.isBlank()) ? "SCHEDULED" : eventStatus;
        this.createdAt = createdAt;
    }

    public void updateMetadata(String title, String location, String startDateTime,
                               String endDateTime, String eventStatus) {
        if (title != null && !title.isBlank()) {
            this.title = title;
        }
        if (location != null && !location.isBlank()) {
            this.location = location;
        }
        if (startDateTime != null && !startDateTime.isBlank()) {
            this.startDateTime = startDateTime;
        }
        if (endDateTime != null && !endDateTime.isBlank()) {
            this.endDateTime = endDateTime;
        }
        if (eventStatus != null && !eventStatus.isBlank()) {
            this.eventStatus = eventStatus;
        }
    }

    @PrePersist
    void setCreatedAtIfMissing() {
        if (createdAt == null) {
            createdAt = Instant.now();
        }
    }

    public UUID getEventId() { return eventId; }
    public UUID getGroupId() { return groupId; }
    public Long getMessageId() { return messageId; }
    public String getTitle() { return title; }
    public String getDescription() { return description; }
    public String getLocation() { return location; }
    public String getStartDateTime() { return startDateTime; }
    public String getEndDateTime() { return endDateTime; }
    public String getEventStatus() { return eventStatus; }
    public Instant getCreatedAt() { return createdAt; }
}
