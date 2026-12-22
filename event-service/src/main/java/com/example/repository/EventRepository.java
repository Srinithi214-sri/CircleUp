package com.example.repository;

import com.example.entity.Event;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface EventRepository extends JpaRepository<Event, UUID> {
    Optional<Event> findEventByEventId(UUID eventId);

    // One group's events, soonest first
    List<Event> findByGroupIdOrderByEventTimeAsc(UUID groupId);

    // One DELETE statement for all of them, instead of loading each row first. Returns how many were deleted.
    @Modifying
    @Query("delete from Event e where e.groupId = :groupId")
    int deleteByGroupId(@Param("groupId") UUID groupId);
}
