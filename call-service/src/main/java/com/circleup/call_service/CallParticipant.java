package com.circleup.call_service;

import java.time.Instant;
import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.IdClass;
import jakarta.persistence.Table;

@Entity
@Table(name = "call_participants")
@IdClass(CallParticipantId.class)
public class CallParticipant {
    public static final String STATUS_INVITED = "INVITED";
    public static final String STATUS_JOINED = "JOINED";
    public static final String STATUS_LEFT = "LEFT";
    public static final String STATUS_MISSED = "MISSED";

    @Id
    @Column(name = "call_id", nullable = false, updatable = false)
    private UUID callId;

    @Id
    @Column(name = "user_id", nullable = false, updatable = false)
    private UUID userId;

    @Column(nullable = false)
    private boolean invited;

    @Column(nullable = false, length = 20)
    private String status;

    @Column(name = "joined_at")
    private Instant joinedAt;

    @Column(name = "left_at")
    private Instant leftAt;

    // Asked to join, and has until this moment to appear in the LiveKit room. Null once they are there.
    @Column(name = "connecting_until")
    private Instant connectingUntil;

    // Taken out of the circle during the call
    @Column(nullable = false)
    private boolean removed;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected CallParticipant() {
    }

    public static CallParticipant hostJoined(UUID callId, UUID userId, Instant now) {
        CallParticipant p = new CallParticipant();
        p.callId = callId;
        p.userId = userId;
        p.invited = false;
        p.status = STATUS_JOINED;
        p.joinedAt = now;
        p.updatedAt = now;
        return p;
    }

    public static CallParticipant invited(UUID callId, UUID userId, Instant now) {
        CallParticipant p = new CallParticipant();
        p.callId = callId;
        p.userId = userId;
        p.invited = true;
        p.status = STATUS_INVITED;
        p.updatedAt = now;
        return p;
    }

    public void markJoined(Instant now) {
        if (this.joinedAt == null) {
            this.joinedAt = now;
        }
        this.leftAt = null;
        this.removed = false;
        this.status = STATUS_JOINED;
        this.updatedAt = now;
    }

    public void markLeft(Instant now) {
        this.status = STATUS_LEFT;
        this.leftAt = now;
        this.connectingUntil = null;
        this.updatedAt = now;
    }

    public void connecting(Instant until) {
        this.connectingUntil = until;
    }

    public boolean isConnecting(Instant now) {
        return connectingUntil != null && connectingUntil.isAfter(now);
    }

    public void seenInRoom(Instant now) {
        if (!isJoined()) {
            markJoined(now);
        }
        this.connectingUntil = null;
    }

    public void remove(Instant now) {
        if (isJoined()) {
            markLeft(now);
        }
        this.removed = true;
        this.updatedAt = now;
    }

    public boolean isRemoved() {
        return removed;
    }

    public void markMissedIfNeverJoined(Instant now) {
        if (STATUS_INVITED.equals(this.status) && this.joinedAt == null) {
            this.status = STATUS_MISSED;
            this.updatedAt = now;
        } else if (STATUS_JOINED.equals(this.status)) {
            this.status = STATUS_LEFT;
            this.leftAt = now;
            this.updatedAt = now;
        }
    }

    public boolean isJoined() {
        return STATUS_JOINED.equals(status);
    }

    public UUID getCallId() { return callId; }
    public UUID getUserId() { return userId; }
    public boolean isInvited() { return invited; }
    public String getStatus() { return status; }
    public Instant getJoinedAt() { return joinedAt; }
    public Instant getLeftAt() { return leftAt; }
    public Instant getUpdatedAt() { return updatedAt; }
}
