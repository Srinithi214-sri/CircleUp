package com.example.repository;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.example.entity.Event;
import com.example.entity.EventRsvp;
import com.example.entity.RsvpStatus;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.PageRequest;

@DataJpaTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:event-jpa-test;MODE=PostgreSQL;DB_CLOSE_DELAY=-1",
        "spring.datasource.driver-class-name=org.h2.Driver",
        "spring.datasource.username=sa",
        "spring.datasource.password=",
        "spring.flyway.enabled=false",
        "spring.jpa.hibernate.ddl-auto=create-drop"
})
class EventRepositoryTest {
    @Autowired EventRepository eventRepository;
    @Autowired EventRSVPRepository rsvpRepository;

    @Test
    void cascadesRsvpsOnDeleteAndSupportsPagination() {
        UUID groupId = UUID.randomUUID();
        UUID creatorId = UUID.randomUUID();
        Instant base = Instant.parse("2027-01-10T10:00:00Z");

        Event e1 = Event.create(groupId, creatorId, "First", null, "Hall", base, base.plus(1, ChronoUnit.HOURS));
        e1.addRsvp(EventRsvp.create(e1, creatorId, RsvpStatus.YES));
        e1 = eventRepository.saveAndFlush(e1);

        Event e2 = Event.create(groupId, creatorId, "Second", null, "Hall",
                base.plus(1, ChronoUnit.DAYS), base.plus(1, ChronoUnit.DAYS).plus(1, ChronoUnit.HOURS));
        e2 = eventRepository.saveAndFlush(e2);

        var page0 = eventRepository.findAllByGroupIdOrderByStartDateTimeAsc(groupId, PageRequest.of(0, 1));
        assertEquals(2, page0.getTotalElements());
        assertEquals("First", page0.getContent().getFirst().getTitle());
        assertTrue(page0.hasNext());

        var counts = rsvpRepository.countByEventIdsAndStatus(List.of(e1.getEventId()));
        assertEquals(1, counts.size());
        assertEquals(1L, counts.getFirst().getCnt());

        eventRepository.delete(e1);
        eventRepository.flush();
        assertTrue(rsvpRepository.findAllByEvent_EventIdOrderByCreatedAtAsc(e1.getEventId()).isEmpty());
        assertEquals(1, eventRepository.findAllByGroupId(groupId).size());
    }

    @Test
    void enforcesUniqueConstraintOnEventAndUserRsvp() {
        UUID groupId = UUID.randomUUID();
        UUID userId = UUID.randomUUID();
        Instant base = Instant.parse("2027-01-10T10:00:00Z");

        Event event = eventRepository.saveAndFlush(
                Event.create(groupId, userId, "Unique Test", null, "Hall", base, base.plus(1, ChronoUnit.HOURS)));
        rsvpRepository.saveAndFlush(EventRsvp.create(event, userId, RsvpStatus.YES));

        assertThrows(DataIntegrityViolationException.class,
                () -> rsvpRepository.saveAndFlush(EventRsvp.create(event, userId, RsvpStatus.NO)));
    }
}
