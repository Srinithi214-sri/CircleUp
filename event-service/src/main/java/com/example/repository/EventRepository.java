package com.example.repository;

import com.example.entity.Event;
import jakarta.persistence.LockModeType;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface EventRepository extends JpaRepository<Event, UUID> {
    Page<Event> findAllByGroupIdOrderByStartDateTimeAsc(UUID groupId, Pageable pageable);

    Page<Event> findAllByCreatedByOrderByStartDateTimeAsc(UUID createdBy, Pageable pageable);

    List<Event> findAllByGroupId(UUID groupId);

    List<Event> findAllByEventIdIn(Collection<UUID> eventIds);

    @Lock(LockModeType.PESSIMISTIC_READ)
    @Query("SELECT e FROM Event e WHERE e.eventId = :eventId")
    Optional<Event> findByIdForRead(@Param("eventId") UUID eventId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT e FROM Event e WHERE e.eventId = :eventId")
    Optional<Event> findByIdForUpdate(@Param("eventId") UUID eventId);
}
