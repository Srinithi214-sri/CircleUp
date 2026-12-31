package com.circleup.call_service;

import java.time.Instant;
import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.PrePersist;
import jakarta.persistence.PreUpdate;
import jakarta.persistence.Table;

@Entity
@Table(name = "calls")
public class CallRecord {
    public static final String STATUS_ACTIVE = "ACTIVE";
    public static final String STATUS_ENDED = "ENDED";
    public static final String REASON_HOST_ENDED = "HOST_ENDED";
    public static final String REASON_ALL_LEFT = "ALL_LEFT";
    public static final String REASON_CIRCLE_DELETED = "CIRCLE_DELETED";

    @Id
    @Column(name = "call_id", nullable = false, updatable = false)
    private UUID callId;

    @Column(name = "event_id", updatable = false)
    private UUID eventId;

    @Column(name = "group_id", nullable = false, updatable = false)
    private UUID groupId;

    @Column(name = "event_title", length = 200)
    private String eventTitle;

    @Column(name = "host_user_id", nullable = false, updatable = false)
    private UUID hostUserId;

    @Column(name = "host_name", nullable = false, length = 100)
    private String hostName;

    @Column(name = "room_name", nullable = false, length = 120, updatable = false)
    private String roomName;

    @Column(nullable = false, length = 20)
    private String status;

    @Column(name = "ended_reason", length = 32)
    private String endedReason;

    @Column(name = "started_at", nullable = false, updatable = false)
    private Instant startedAt;

    @Column(name = "ended_at")
    private Instant endedAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected CallRecord() {
    }

    public static CallRecord startEventCall(UUID eventId, UUID groupId, String eventTitle,
                                            UUID hostUserId, String hostName, Instant now) {
        CallRecord call = startCircleCall(groupId, hostUserId, hostName, now);
        call.eventId = eventId;
        call.eventTitle = shorten(eventTitle, 200);
        return call;
    }

    public static CallRecord startCircleCall(UUID groupId, UUID hostUserId, String hostName, Instant now) {
        CallRecord call = new CallRecord();
        call.callId = UUID.randomUUID();
        call.groupId = groupId;
        call.hostUserId = hostUserId;
        call.hostName = hostName == null || hostName.isBlank() ? "Member" : shorten(hostName.trim(), 100);
        // A new room for every call: a login token for an earlier one does not open it
        call.roomName = "call-" + call.callId;
        call.status = STATUS_ACTIVE;
        call.startedAt = now;
        call.updatedAt = now;
        return call;
    }

    private static String shorten(String text, int max) {
        return text == null || text.length() <= max ? text : text.substring(0, max);
    }

    public boolean isActive() {
        return STATUS_ACTIVE.equals(status);
    }

    public void end(String reason, Instant now) {
        this.status = STATUS_ENDED;
        this.endedReason = reason;
        this.endedAt = now;
        this.updatedAt = now;
    }

    @PrePersist
    void onCreate() {
        if (startedAt == null) {
            startedAt = Instant.now();
        }
        updatedAt = startedAt;
    }

    @PreUpdate
    void onUpdate() {
        updatedAt = Instant.now();
    }

    public UUID getCallId() { return callId; }
    public UUID getEventId() { return eventId; }
    public UUID getGroupId() { return groupId; }
    public String getEventTitle() { return eventTitle; }
    public UUID getHostUserId() { return hostUserId; }
    public String getHostName() { return hostName; }
    public String getRoomName() { return roomName; }
    public String getStatus() { return status; }
    public String getEndedReason() { return endedReason; }
    public Instant getStartedAt() { return startedAt; }
    public Instant getEndedAt() { return endedAt; }
    public Instant getUpdatedAt() { return updatedAt; }
}
