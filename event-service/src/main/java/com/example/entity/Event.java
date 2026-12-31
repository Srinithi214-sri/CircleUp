package com.example.entity;

import com.example.service.EventTimeZoneSupport;
import jakarta.persistence.CascadeType;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.OneToMany;
import jakarta.persistence.PrePersist;
import jakarta.persistence.PreUpdate;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

@Entity
@Table(name = "events", indexes = {
        @Index(name = "idx_events_group_start", columnList = "group_id, start_date_time"),
        @Index(name = "idx_events_created_by", columnList = "created_by_user_id")
})
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class Event {
    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID eventId;

    @Column(name = "group_id", nullable = false, updatable = false)
    private UUID groupId;

    @Column(name = "created_by_user_id", nullable = false, updatable = false)
    private UUID createdBy;

    @Column(nullable = false, length = 200)
    private String title;

    @Column(columnDefinition = "text")
    private String description;

    @Column(nullable = false, length = 255)
    private String location;

    @Column(name = "start_date_time", nullable = false)
    private Instant startDateTime;

    @Column(name = "end_date_time", nullable = false)
    private Instant endDateTime;

    @Column(name = "time_zone", nullable = false, length = 64)
    private String timeZone = EventTimeZoneSupport.DEFAULT_TIME_ZONE;

    @Column(name = "rsvp_deadline")
    private Instant rsvpDeadline;

    @Enumerated(EnumType.STRING)
    @Column(name = "recurrence_rule", nullable = false, length = 20)
    private RecurrenceRule recurrenceRule = RecurrenceRule.NONE;

    @Column(name = "recurrence_count")
    private Integer recurrenceCount;

    @Column(name = "reminder_offsets_minutes", nullable = false, length = 128)
    private String reminderOffsetsMinutes = "60,1440";

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private EventStatus status;

    @Version
    @Column(nullable = false)
    private Long version;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    @OneToMany(mappedBy = "event", cascade = CascadeType.ALL, orphanRemoval = true)
    private List<EventRsvp> rsvps = new ArrayList<>();

    private Event(UUID groupId, UUID createdBy, String title, String description,
                  String location, Instant startDateTime, Instant endDateTime,
                  String timeZone, Instant rsvpDeadline, RecurrenceRule recurrenceRule,
                  Integer recurrenceCount, String reminderOffsetsMinutes) {
        this.groupId = groupId;
        this.createdBy = createdBy;
        this.title = title;
        this.description = description;
        this.location = location;
        this.startDateTime = startDateTime;
        this.endDateTime = endDateTime;
        this.timeZone = (timeZone == null || timeZone.isBlank()) ? EventTimeZoneSupport.DEFAULT_TIME_ZONE : timeZone;
        this.rsvpDeadline = rsvpDeadline;
        this.recurrenceRule = recurrenceRule == null ? RecurrenceRule.NONE : recurrenceRule;
        this.recurrenceCount = recurrenceCount;
        this.reminderOffsetsMinutes = reminderOffsetsMinutes == null ? "60,1440" : reminderOffsetsMinutes;
        this.status = EventStatus.SCHEDULED;
    }

    public static Event create(UUID groupId, UUID createdBy, String title, String description,
                               String location, Instant startDateTime, Instant endDateTime) {
        return new Event(groupId, createdBy, title, description, location, startDateTime, endDateTime,
                EventTimeZoneSupport.DEFAULT_TIME_ZONE, null, RecurrenceRule.NONE, null, "60,1440");
    }

    public static Event create(UUID groupId, UUID createdBy, String title, String description,
                               String location, Instant startDateTime, Instant endDateTime,
                               String timeZone, Instant rsvpDeadline, RecurrenceRule recurrenceRule,
                               Integer recurrenceCount, List<Integer> reminderOffsetsMinutes) {
        return new Event(groupId, createdBy, title, description, location, startDateTime, endDateTime,
                EventTimeZoneSupport.normalizeZoneId(timeZone),
                rsvpDeadline,
                recurrenceRule,
                EventTimeZoneSupport.validateRecurrenceCount(recurrenceRule, recurrenceCount),
                EventTimeZoneSupport.serializeOffsets(reminderOffsetsMinutes));
    }

    public void update(String title, String description, String location,
                       Instant startDateTime, Instant endDateTime, EventStatus status) {
        update(title, description, location, startDateTime, endDateTime, status,
                this.timeZone, this.rsvpDeadline, this.recurrenceRule, this.recurrenceCount,
                EventTimeZoneSupport.parseOffsetsCsv(this.reminderOffsetsMinutes));
    }

    public void update(String title, String description, String location,
                       Instant startDateTime, Instant endDateTime, EventStatus status,
                       String timeZone, Instant rsvpDeadline, RecurrenceRule recurrenceRule,
                       Integer recurrenceCount, List<Integer> reminderOffsetsMinutes) {
        this.title = title;
        this.description = description;
        this.location = location;
        this.startDateTime = startDateTime;
        this.endDateTime = endDateTime;
        this.timeZone = EventTimeZoneSupport.normalizeZoneId(timeZone);
        this.rsvpDeadline = rsvpDeadline;
        this.recurrenceRule = recurrenceRule == null ? RecurrenceRule.NONE : recurrenceRule;
        this.recurrenceCount = EventTimeZoneSupport.validateRecurrenceCount(this.recurrenceRule, recurrenceCount);
        this.reminderOffsetsMinutes = EventTimeZoneSupport.serializeOffsets(reminderOffsetsMinutes);
        if (status != null) {
            this.status = status;
        }
        this.updatedAt = Instant.now();
    }

    public boolean isRsvpDeadlinePassed(Instant now) {
        return rsvpDeadline != null && !now.isBefore(rsvpDeadline);
    }

    public List<Integer> reminderOffsetsList() {
        return EventTimeZoneSupport.parseOffsetsCsv(reminderOffsetsMinutes);
    }

    public void addRsvp(EventRsvp rsvp) {
        rsvps.add(rsvp);
        rsvp.setEvent(this);
    }

    @PrePersist
    void createTimestamps() {
        createdAt = Instant.now();
        updatedAt = createdAt;
        if (timeZone == null || timeZone.isBlank()) {
            timeZone = EventTimeZoneSupport.DEFAULT_TIME_ZONE;
        }
        if (recurrenceRule == null) {
            recurrenceRule = RecurrenceRule.NONE;
        }
        if (reminderOffsetsMinutes == null) {
            reminderOffsetsMinutes = "60,1440";
        }
    }

    @PreUpdate
    void updateTimestamp() {
        updatedAt = Instant.now();
    }
}
