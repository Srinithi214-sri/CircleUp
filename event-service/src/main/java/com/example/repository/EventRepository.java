package com.example.repository;

import com.example.entity.Event;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface EventRepository extends JpaRepository<Event, UUID> {
    Optional<Event> findEventByEventId(UUID eventId);

    List<Event> findAllByCreatedBy(UUID createdBy);
    List<Event> findAllByGroupIdOrderByStartDateTimeAsc(UUID groupId);
}
