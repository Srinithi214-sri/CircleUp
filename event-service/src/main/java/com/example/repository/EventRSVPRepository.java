package com.example.repository;

import com.example.entity.EventRsvp;
import com.example.entity.RsvpStatus;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface EventRSVPRepository extends JpaRepository<EventRsvp, UUID> {
    Optional<EventRsvp> findByEvent_EventIdAndUserId(UUID eventId, UUID userId);

    List<EventRsvp> findAllByEvent_EventIdOrderByCreatedAtAsc(UUID eventId);

    Page<EventRsvp> findAllByEvent_EventIdOrderByCreatedAtAsc(UUID eventId, Pageable pageable);

    List<EventRsvp> findAllByEvent_EventIdInAndUserId(Collection<UUID> eventIds, UUID userId);

    @Query("SELECT r.event.eventId AS eventId, r.status AS status, COUNT(r) AS cnt "
            + "FROM EventRsvp r WHERE r.event.eventId IN :eventIds "
            + "GROUP BY r.event.eventId, r.status")
    List<EventStatusCount> countByEventIdsAndStatus(@Param("eventIds") Collection<UUID> eventIds);

    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query(value = """
            INSERT INTO event_rsvps (rsvp_id, event_id, user_id, status, created_at, updated_at)
            VALUES (:rsvpId, :eventId, :userId, :status, :now, :now)
            ON CONFLICT (event_id, user_id)
            DO UPDATE SET status = EXCLUDED.status, updated_at = EXCLUDED.updated_at
            """, nativeQuery = true)
    int upsertRsvp(@Param("rsvpId") UUID rsvpId,
                   @Param("eventId") UUID eventId,
                   @Param("userId") UUID userId,
                   @Param("status") String status,
                   @Param("now") Instant now);

    interface EventStatusCount {
        UUID getEventId();
        RsvpStatus getStatus();
        long getCnt();
    }
}
