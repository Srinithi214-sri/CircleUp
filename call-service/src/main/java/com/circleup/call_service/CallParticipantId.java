package com.circleup.call_service;

import java.io.Serializable;
import java.util.Objects;
import java.util.UUID;

public class CallParticipantId implements Serializable {
    private UUID callId;
    private UUID userId;

    public CallParticipantId() {
    }

    public CallParticipantId(UUID callId, UUID userId) {
        this.callId = callId;
        this.userId = userId;
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof CallParticipantId that)) return false;
        return Objects.equals(callId, that.callId) && Objects.equals(userId, that.userId);
    }

    @Override
    public int hashCode() {
        return Objects.hash(callId, userId);
    }
}
