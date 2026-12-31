package com.example.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.example.entity.Event;
import com.example.entity.RecurrenceRule;
import com.example.exception.InvalidEventDateException;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class EventTimeZoneAndRecurrenceTest {

    @Test
    void validatesTimeZoneAndFormatsInEventZone() {
        assertEquals("UTC", EventTimeZoneSupport.normalizeZoneId(null));
        assertEquals("Asia/Kolkata", EventTimeZoneSupport.normalizeZoneId(" Asia/Kolkata "));
        assertThrows(InvalidEventDateException.class, () -> EventTimeZoneSupport.parseZone("Mars/Olympus"));

        // 12:30 UTC == 18:00 IST
        String ist = EventTimeZoneSupport.formatInZone(Instant.parse("2027-01-10T12:30:00Z"), "Asia/Kolkata");
        assertTrue(ist.contains("18:00"), "Expected 18:00 IST but got: " + ist);
        assertTrue(ist.contains("IST"), "Expected IST label but got: " + ist);
    }

    @Test
    void recurringDailyEventPreservesLocalWallClockAcrossSpringForwardDst() {
        // US DST spring-forward occurs on 2027-03-14 in America/New_York (02:00 -> 03:00).
        ZoneId ny = ZoneId.of("America/New_York");
        Instant start = ZonedDateTime.of(2027, 3, 13, 9, 0, 0, 0, ny).toInstant(); // EST (UTC-5) -> 14:00Z
        Instant end = ZonedDateTime.of(2027, 3, 13, 10, 0, 0, 0, ny).toInstant();

        Event event = Event.create(
                UUID.randomUUID(), UUID.randomUUID(), "Standup", null, "Zoom",
                start, end, "America/New_York", null, RecurrenceRule.DAILY, 3, List.of(60));

        List<EventTimeZoneSupport.EventOccurrence> occurrences = EventTimeZoneSupport.generateOccurrences(event, 3);
        assertEquals(3, occurrences.size());
        // Day 1: 09:00 EST (14:00Z), Day 2: 09:00 EDT (13:00Z), Day 3: 09:00 EDT (13:00Z).
        assertEquals(9, occurrences.get(0).startDateTime().atZone(ny).getHour());
        assertEquals(9, occurrences.get(1).startDateTime().atZone(ny).getHour());
        assertEquals(9, occurrences.get(2).startDateTime().atZone(ny).getHour());
        assertEquals(Instant.parse("2027-03-14T13:00:00Z"), occurrences.get(1).startDateTime());
    }

    @Test
    void normalizesAndBoundsReminderOffsets() {
        assertEquals(List.of(15, 60, 1440), EventTimeZoneSupport.normalizeReminderOffsets(List.of(1440, 15, 60, 60)));
        assertThrows(InvalidEventDateException.class, () -> EventTimeZoneSupport.normalizeReminderOffsets(List.of(0)));
        assertThrows(InvalidEventDateException.class,
                () -> EventTimeZoneSupport.normalizeReminderOffsets(List.of(1, 2, 3, 4, 5, 6)));
    }
}
