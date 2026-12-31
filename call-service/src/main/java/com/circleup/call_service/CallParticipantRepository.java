package com.circleup.call_service;

import java.util.List;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;

public interface CallParticipantRepository extends JpaRepository<CallParticipant, CallParticipantId> {
    List<CallParticipant> findByCallId(UUID callId);

    List<CallParticipant> findByUserIdOrderByUpdatedAtDesc(UUID userId);
}
