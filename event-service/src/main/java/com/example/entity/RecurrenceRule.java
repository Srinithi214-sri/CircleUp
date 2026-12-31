package com.example.entity;

import java.time.Instant;
import java.time.ZoneId;
import java.time.ZonedDateTime;

public enum RecurrenceRule {
    NONE,
    DAILY,
    WEEKLY,
    MONTHLY;

    /**
     * Advances an instant in the event's IANA time zone so recurring events keep
     * the same wall-clock hour across DST transitions.
     */
    public Instant advance(Instant current, ZoneId zone) {
        ZonedDateTime zdt = current.atZone(zone);
        return switch (this) {
            case NONE -> current;
            case DAILY -> zdt.plusDays(1).toInstant();
            case WEEKLY -> zdt.plusWeeks(1).toInstant();
            case MONTHLY -> zdt.plusMonths(1).toInstant();
        };
    }
}
