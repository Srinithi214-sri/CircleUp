package com.example.repository;

import com.example.entity.EventRsvp;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface EventRsvpRepository extends JpaRepository<EventRsvp, UUID> {

    // RSVPs point at their event with a foreign key, so they must go before the group's events do
    @Modifying
    @Query("delete from EventRsvp r where r.event.eventId in "
            + "(select e.eventId from Event e where e.groupId = :groupId)")
    int deleteByGroupId(@Param("groupId") UUID groupId);
}
