package com.example.repository;

import com.example.entity.EventRsvp;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface EventRSVPRepository extends JpaRepository<EventRsvp, UUID> {
    Optional<EventRsvp> findByEvent_EventIdAndUserId(UUID eventId, UUID userId);
    List<EventRsvp> findAllByEvent_EventIdOrderByCreatedAtAsc(UUID eventId);
}
