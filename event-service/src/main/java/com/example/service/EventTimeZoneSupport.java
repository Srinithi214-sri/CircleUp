package com.example.service;

import com.example.entity.Event;
import com.example.entity.RecurrenceRule;
import com.example.exception.InvalidEventDateException;
import java.time.DateTimeException;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.TreeSet;
import java.util.stream.Collectors;

/**
 * Validated IANA time zone handling, recurring occurrence generation (DST-safe),
 * and reminder offset normalization.
 */
public final class EventTimeZoneSupport {
    public static final String DEFAULT_TIME_ZONE = "UTC";
    public static final List<Integer> DEFAULT_REMINDER_OFFSETS = List.of(60, 1440);
    public static final int MAX_REMINDER_OFFSET_MINUTES = 43_200; // 30 days
    public static final int MAX_REMINDERS_PER_EVENT = 5;
    public static final int MAX_RECURRENCE_COUNT = 52;

    private static final DateTimeFormatter DISPLAY_FMT =
            DateTimeFormatter.ofPattern("d MMM, HH:mm z", Locale.ENGLISH);

    private EventTimeZoneSupport() {
    }

    public static ZoneId parseZone(String rawZone) {
        if (rawZone == null || rawZone.isBlank()) {
            return ZoneId.of(DEFAULT_TIME_ZONE);
        }
        try {
            return ZoneId.of(rawZone.trim());
        } catch (DateTimeException exception) {
            throw new InvalidEventDateException("Invalid IANA time zone: " + rawZone);
        }
    }

    public static String normalizeZoneId(String rawZone) {
        return parseZone(rawZone).getId();
    }

    public static String formatInZone(Instant instant, String timeZone) {
        ZoneId zone = parseZone(timeZone);
        return DISPLAY_FMT.format(instant.atZone(zone));
    }

    public static List<Integer> normalizeReminderOffsets(List<Integer> offsets) {
        if (offsets == null) {
            return DEFAULT_REMINDER_OFFSETS;
        }
        if (offsets.isEmpty()) {
            return List.of();
        }
        TreeSet<Integer> sorted = new TreeSet<>();
        for (Integer value : offsets) {
            if (value == null || value < 1 || value > MAX_REMINDER_OFFSET_MINUTES) {
                throw new InvalidEventDateException(
                        "Reminder offset must be between 1 and " + MAX_REMINDER_OFFSET_MINUTES + " minutes");
            }
            sorted.add(value);
        }
        if (sorted.size() > MAX_REMINDERS_PER_EVENT) {
            throw new InvalidEventDateException(
                    "At most " + MAX_REMINDERS_PER_EVENT + " reminders can be configured per event");
        }
        return List.copyOf(sorted);
    }

    public static String serializeOffsets(List<Integer> offsets) {
        return normalizeReminderOffsets(offsets).stream()
                .map(String::valueOf)
                .collect(Collectors.joining(","));
    }

    public static List<Integer> parseOffsetsCsv(String csv) {
        if (csv == null || csv.isBlank()) {
            return List.of();
        }
        return Arrays.stream(csv.split(","))
                .map(String::trim)
                .filter(s -> !s.isEmpty())
                .map(Integer::valueOf)
                .sorted()
                .toList();
    }

    public static Integer validateRecurrenceCount(RecurrenceRule rule, Integer count) {
        if (rule == null || rule == RecurrenceRule.NONE) {
            return null;
        }
        if (count == null) {
            return 10;
        }
        if (count < 1 || count > MAX_RECURRENCE_COUNT) {
            throw new InvalidEventDateException(
                    "Recurrence count must be between 1 and " + MAX_RECURRENCE_COUNT);
        }
        return count;
    }

    public record EventOccurrence(int index, Instant startDateTime, Instant endDateTime,
                                  String formattedStart, String formattedEnd, String timeZone) {
    }

    /** Generates DST-safe occurrences in the event's IANA time zone. */
    public static List<EventOccurrence> generateOccurrences(Event event, int maxCount) {
        ZoneId zone = parseZone(event.getTimeZone());
        RecurrenceRule rule = event.getRecurrenceRule() == null ? RecurrenceRule.NONE : event.getRecurrenceRule();
        Duration duration = Duration.between(event.getStartDateTime(), event.getEndDateTime());
        int total = rule == RecurrenceRule.NONE
                ? 1
                : Math.min(Math.max(1, maxCount),
                        event.getRecurrenceCount() == null ? MAX_RECURRENCE_COUNT : event.getRecurrenceCount());

        List<EventOccurrence> occurrences = new ArrayList<>(total);
        Instant currentStart = event.getStartDateTime();
        for (int i = 0; i < total; i++) {
            Instant currentEnd = currentStart.plus(duration);
            occurrences.add(new EventOccurrence(
                    i + 1,
                    currentStart,
                    currentEnd,
                    DISPLAY_FMT.format(currentStart.atZone(zone)),
                    DISPLAY_FMT.format(currentEnd.atZone(zone)),
                    zone.getId()));
            if (rule == RecurrenceRule.NONE) {
                break;
            }
            currentStart = rule.advance(currentStart, zone);
        }
        return occurrences;
    }

    public static String humanOffset(int minutesBefore) {
        if (minutesBefore % 1440 == 0) {
            int days = minutesBefore / 1440;
            return days == 1 ? "1 day" : days + " days";
        }
        if (minutesBefore % 60 == 0) {
            int hours = minutesBefore / 60;
            return hours == 1 ? "1 hour" : hours + " hours";
        }
        return minutesBefore == 1 ? "1 minute" : minutesBefore + " minutes";
    }
}
