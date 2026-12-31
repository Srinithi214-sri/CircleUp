package com.example.service;

import com.example.cache.EventCache;
import com.example.dto.CreateEventRequest;
import com.example.dto.EventResponse;
import com.example.dto.PageResponse;
import com.example.dto.RSVPSummaryResponse;
import com.example.dto.UpdateEventRequest;
import com.example.entity.Event;
import com.example.entity.EventRsvp;
import com.example.entity.EventStatus;
import com.example.entity.RecurrenceRule;
import com.example.entity.RsvpStatus;
import com.example.exception.EventAlreadyCancelledException;
import com.example.exception.EventNotFoundException;
import com.example.exception.InvalidEventDateException;
import com.example.exception.InvalidEventStateException;
import com.example.exception.UnauthorizedEventOperationException;
import com.example.exception.UserNotGroupMemberException;
import com.example.repository.EventRSVPRepository;
import com.example.repository.EventRepository;
import com.example.security.CurrentUserProvider;
import com.example.service.ChatPollClient.EventPollPayload;
import com.example.service.ChatPollClient.EventPollUpdatePayload;
import com.example.service.EventTimeZoneSupport.EventOccurrence;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class EventService {
    public static final int DEFAULT_PAGE_SIZE = 20;
    public static final int MAX_PAGE_SIZE = 100;

    private final EventRepository eventRepository;
    private final EventRSVPRepository rsvpRepository;
    private final CurrentUserProvider currentUserProvider;
    private final GroupMembershipVerifier groupMembershipVerifier;
    private final EventCache eventCache;
    private final EventNotifier eventNotifier;
    private final EventPollPublisher pollPublisher;
    private final EventReminderJobService reminderJobService;

    @Autowired
    public EventService(EventRepository eventRepository,
                        EventRSVPRepository rsvpRepository,
                        CurrentUserProvider currentUserProvider,
                        GroupMembershipVerifier groupMembershipVerifier,
                        EventCache eventCache,
                        EventNotifier eventNotifier,
                        @Autowired(required = false) EventPollPublisher pollPublisher,
                        @Autowired(required = false) EventReminderJobService reminderJobService) {
        this.eventRepository = eventRepository;
        this.rsvpRepository = rsvpRepository;
        this.currentUserProvider = currentUserProvider;
        this.groupMembershipVerifier = groupMembershipVerifier;
        this.eventCache = eventCache;
        this.eventNotifier = eventNotifier;
        this.pollPublisher = pollPublisher;
        this.reminderJobService = reminderJobService;
    }

    public EventService(EventRepository eventRepository,
                        EventRSVPRepository rsvpRepository,
                        CurrentUserProvider currentUserProvider,
                        GroupMembershipVerifier groupMembershipVerifier,
                        EventCache eventCache,
                        EventNotifier eventNotifier,
                        EventPollPublisher pollPublisher) {
        this(eventRepository, rsvpRepository, currentUserProvider, groupMembershipVerifier,
                eventCache, eventNotifier, pollPublisher, null);
    }

    public EventService(EventRepository eventRepository,
                        EventRSVPRepository rsvpRepository,
                        CurrentUserProvider currentUserProvider,
                        GroupMembershipVerifier groupMembershipVerifier,
                        EventCache eventCache,
                        EventNotifier eventNotifier) {
        this(eventRepository, rsvpRepository, currentUserProvider, groupMembershipVerifier,
                eventCache, eventNotifier, null, null);
    }

    @Transactional
    public EventResponse createEvent(UUID groupId, CreateEventRequest request) {
        validateDateRange(request.getStartDateTime(), request.getEndDateTime());
        validateRsvpDeadline(request.getRsvpDeadline(), request.getStartDateTime());
        if (!request.getStartDateTime().isAfter(Instant.now())) {
            throw new InvalidEventDateException("Start date and time must be in the future");
        }
        String normalizedZone = EventTimeZoneSupport.normalizeZoneId(request.getTimeZone());
        RecurrenceRule rule = request.getRecurrenceRule() == null ? RecurrenceRule.NONE : request.getRecurrenceRule();
        Integer count = EventTimeZoneSupport.validateRecurrenceCount(rule, request.getRecurrenceCount());
        List<Integer> offsets = EventTimeZoneSupport.normalizeReminderOffsets(request.getReminderOffsetsMinutes());

        UUID creatorId = currentUserProvider.currentUserId();
        requireGroupMember(groupId, creatorId);

        Event event = Event.create(groupId, creatorId, request.getTitle(), request.getDescription(),
                request.getLocation(), request.getStartDateTime(), request.getEndDateTime(),
                normalizedZone, request.getRsvpDeadline(), rule, count, offsets);
        EventRsvp creatorRsvp = EventRsvp.create(event, creatorId, RsvpStatus.YES);
        event.addRsvp(creatorRsvp);
        Event saved = eventRepository.saveAndFlush(event);

        if (reminderJobService != null) {
            reminderJobService.scheduleReminders(saved);
        }

        eventCache.invalidateGroupEventsAfterCommit(groupId);
        eventNotifier.eventCreatedAfterCommit(saved);
        if (pollPublisher != null) {
            RSVPSummaryResponse initialCounts = new RSVPSummaryResponse(1, 0, 0, 1);
            pollPublisher.publishCreatedAfterCommit(
                    EventPollPayload.from(saved, currentUserProvider.currentDisplayName(), initialCounts));
        }
        return toResponse(saved);
    }

    @Transactional(readOnly = true)
    public PageResponse<EventResponse> getEventsByGroup(UUID groupId, int page, int size) {
        requireGroupMember(groupId, currentUserProvider.currentUserId());
        Pageable pageable = boundedPageable(page, size);
        String sortKey = pageable.getSort().toString();

        return eventCache.getGroupEventsPage(groupId, pageable.getPageNumber(), pageable.getPageSize(), sortKey)
                .orElseGet(() -> {
                    Page<EventResponse> result = eventRepository
                            .findAllByGroupIdOrderByStartDateTimeAsc(groupId, pageable)
                            .map(this::toResponse);
                    PageResponse<EventResponse> response = toPageResponse(result);
                    eventCache.cacheGroupEventsPage(groupId, pageable.getPageNumber(), pageable.getPageSize(),
                            sortKey, response);
                    return response;
                });
    }

    @Transactional(readOnly = true)
    public EventResponse getEventById(UUID eventId) {
        UUID userId = currentUserProvider.currentUserId();
        var cached = eventCache.getEvent(eventId);
        if (cached.isPresent()) {
            requireGroupMember(cached.get().groupId(), userId);
            return cached.get();
        }
        Event event = findEvent(eventId);
        requireGroupMember(event.getGroupId(), userId);
        EventResponse response = toResponse(event);
        eventCache.cacheEvent(eventId, response);
        return response;
    }

    @Transactional(readOnly = true)
    public List<EventOccurrence> getOccurrences(UUID eventId, int count) {
        Event event = findEvent(eventId);
        requireGroupMember(event.getGroupId(), currentUserProvider.currentUserId());
        int safeCount = Math.min(Math.max(count, 1), EventTimeZoneSupport.MAX_RECURRENCE_COUNT);
        return EventTimeZoneSupport.generateOccurrences(event, safeCount);
    }

    @Transactional
    public EventResponse updateEvent(UUID eventId, UpdateEventRequest request) {
        Event event = eventRepository.findByIdForUpdate(eventId)
                .orElseThrow(() -> new EventNotFoundException(eventId));
        UUID userId = currentUserProvider.currentUserId();
        requireCreator(event, userId);
        requireGroupMember(event.getGroupId(), userId);

        if (event.getStatus() == EventStatus.CANCELLED) {
            throw new EventAlreadyCancelledException();
        }
        if (event.getStatus() == EventStatus.COMPLETED) {
            throw new InvalidEventStateException("Completed events cannot be modified");
        }

        validateDateRange(request.getStartDateTime(), request.getEndDateTime());
        Instant nextDeadline = request.getRsvpDeadline() != null ? request.getRsvpDeadline() : event.getRsvpDeadline();
        validateRsvpDeadline(nextDeadline, request.getStartDateTime());
        if (!request.getStartDateTime().equals(event.getStartDateTime())
                && !request.getStartDateTime().isAfter(Instant.now())) {
            throw new InvalidEventDateException("Rescheduled start date and time must be in the future");
        }

        String nextZone = request.getTimeZone() == null || request.getTimeZone().isBlank()
                ? event.getTimeZone()
                : EventTimeZoneSupport.normalizeZoneId(request.getTimeZone());
        RecurrenceRule nextRule = request.getRecurrenceRule() == null
                ? event.getRecurrenceRule() : request.getRecurrenceRule();
        Integer nextCount = request.getRecurrenceCount() == null && request.getRecurrenceRule() == null
                ? event.getRecurrenceCount()
                : EventTimeZoneSupport.validateRecurrenceCount(nextRule, request.getRecurrenceCount());
        List<Integer> nextOffsets = request.getReminderOffsetsMinutes() == null
                ? event.reminderOffsetsList()
                : EventTimeZoneSupport.normalizeReminderOffsets(request.getReminderOffsetsMinutes());

        EventStatus previousStatus = event.getStatus();
        Instant previousStart = event.getStartDateTime();
        Instant previousEnd = event.getEndDateTime();
        String previousLocation = event.getLocation();
        String previousZone = event.getTimeZone();
        String previousOffsets = event.getReminderOffsetsMinutes();

        event.update(request.getTitle(), request.getDescription(), request.getLocation(),
                request.getStartDateTime(), request.getEndDateTime(), request.getStatus(),
                nextZone, request.getRsvpDeadline() != null ? request.getRsvpDeadline() : nextDeadline,
                nextRule, nextCount, nextOffsets);
        Event saved = eventRepository.saveAndFlush(event);
        eventCache.invalidateEventAndGroupAfterCommit(eventId, saved.getGroupId());

        boolean timeChanged = !Objects.equals(previousStart, saved.getStartDateTime())
                || !Objects.equals(previousEnd, saved.getEndDateTime())
                || !Objects.equals(previousZone, saved.getTimeZone());
        boolean venueChanged = !Objects.equals(previousLocation, saved.getLocation());
        boolean remindersChanged = !Objects.equals(previousOffsets, saved.getReminderOffsetsMinutes());

        if (reminderJobService != null) {
            if (saved.getStatus() == EventStatus.CANCELLED || saved.getStatus() == EventStatus.COMPLETED) {
                reminderJobService.cancelPendingReminders(eventId);
            } else if (timeChanged || venueChanged || remindersChanged) {
                reminderJobService.cancelPendingReminders(eventId);
                reminderJobService.scheduleReminders(saved);
            }
        }

        if (previousStatus != EventStatus.CANCELLED && saved.getStatus() == EventStatus.CANCELLED) {
            eventNotifier.eventCancelledAfterCommit(saved);
        } else if (saved.getStatus() == EventStatus.SCHEDULED && (timeChanged || venueChanged)) {
            eventNotifier.eventRescheduledAfterCommit(saved, buildRescheduleSummary(saved, timeChanged, venueChanged));
        }

        if (pollPublisher != null) {
            RSVPSummaryResponse counts = loadCounts(eventId);
            pollPublisher.publishUpdatedAfterCommit(EventPollUpdatePayload.from(saved, counts));
        }
        return toResponse(saved);
    }

    @Transactional
    public void deleteEvent(UUID eventId) {
        Event event = eventRepository.findByIdForUpdate(eventId)
                .orElseThrow(() -> new EventNotFoundException(eventId));
        UUID userId = currentUserProvider.currentUserId();
        requireCreator(event, userId);
        requireGroupMember(event.getGroupId(), userId);
        UUID groupId = event.getGroupId();
        if (reminderJobService != null) {
            reminderJobService.cancelPendingReminders(eventId);
        }
        eventRepository.delete(event);
        eventCache.invalidateDeletedEventAfterCommit(eventId, groupId);
        if (event.getStatus() == EventStatus.SCHEDULED) {
            eventNotifier.eventDeletedAfterCommit(event);
        }
    }

    @Transactional
    public int deleteEventsForDeletedGroup(UUID groupId) {
        List<Event> events = eventRepository.findAllByGroupId(groupId);
        if (events.isEmpty()) {
            eventCache.invalidateGroupEventsAfterCommit(groupId);
            return 0;
        }
        for (Event event : events) {
            if (reminderJobService != null) {
                reminderJobService.cancelPendingReminders(event.getEventId());
            }
            eventCache.invalidateDeletedEventAfterCommit(event.getEventId(), groupId);
        }
        eventRepository.deleteAll(events);
        return events.size();
    }

    @Transactional(readOnly = true)
    public PageResponse<EventResponse> getMyEvents(int page, int size) {
        Pageable pageable = boundedPageable(page, size);
        Page<EventResponse> result = eventRepository
                .findAllByCreatedByOrderByStartDateTimeAsc(currentUserProvider.currentUserId(), pageable)
                .map(this::toResponse);
        return toPageResponse(result);
    }

    @Transactional(readOnly = true)
    public Event requireEvent(UUID eventId) {
        return findEvent(eventId);
    }

    @Transactional
    public Event requireEventForReadLock(UUID eventId) {
        return eventRepository.findByIdForRead(eventId)
                .orElseThrow(() -> new EventNotFoundException(eventId));
    }

    @Transactional(readOnly = true)
    public Map<UUID, Event> findEventsByIds(Collection<UUID> eventIds) {
        Map<UUID, Event> map = new LinkedHashMap<>();
        for (Event event : eventRepository.findAllByEventIdIn(eventIds)) {
            map.put(event.getEventId(), event);
        }
        return map;
    }

    private static String buildRescheduleSummary(Event saved, boolean timeChanged, boolean venueChanged) {
        List<String> changes = new ArrayList<>(2);
        if (timeChanged) {
            changes.add("now " + EventTimeZoneSupport.formatInZone(saved.getStartDateTime(), saved.getTimeZone()));
        }
        if (venueChanged) {
            changes.add("venue changed to " + saved.getLocation().strip());
        }
        return String.join(", ", changes);
    }

    private RSVPSummaryResponse loadCounts(UUID eventId) {
        long yes = 0;
        long no = 0;
        long maybe = 0;
        for (EventRSVPRepository.EventStatusCount row : rsvpRepository.countByEventIdsAndStatus(List.of(eventId))) {
            switch (row.getStatus()) {
                case YES -> yes = row.getCnt();
                case NO -> no = row.getCnt();
                case MAYBE -> maybe = row.getCnt();
            }
        }
        return new RSVPSummaryResponse(yes, no, maybe, yes + no + maybe);
    }

    private Event findEvent(UUID eventId) {
        return eventRepository.findById(eventId).orElseThrow(() -> new EventNotFoundException(eventId));
    }

    private void requireGroupMember(UUID groupId, UUID userId) {
        if (!groupMembershipVerifier.isMember(groupId, userId)) {
            throw new UserNotGroupMemberException(groupId);
        }
    }

    private void requireCreator(Event event, UUID userId) {
        if (!event.getCreatedBy().equals(userId)) {
            throw new UnauthorizedEventOperationException("Only the event creator can modify this event");
        }
    }

    private void validateDateRange(Instant start, Instant end) {
        if (start == null || end == null || !end.isAfter(start)) {
            throw new InvalidEventDateException("End date and time must be after start date and time");
        }
    }

    private void validateRsvpDeadline(Instant deadline, Instant start) {
        if (deadline != null && start != null && deadline.isAfter(start)) {
            throw new InvalidEventDateException("RSVP deadline must be at or before the event start time");
        }
    }

    static Pageable boundedPageable(int page, int size) {
        int safePage = Math.max(0, page);
        int safeSize = size <= 0 ? DEFAULT_PAGE_SIZE : Math.min(size, MAX_PAGE_SIZE);
        return PageRequest.of(safePage, safeSize, Sort.by(Sort.Direction.ASC, "startDateTime"));
    }

    private static <T> PageResponse<T> toPageResponse(Page<T> page) {
        return new PageResponse<>(
                page.getContent(),
                page.getNumber(),
                page.getSize(),
                page.getTotalElements(),
                page.getTotalPages(),
                page.hasNext());
    }

    private EventResponse toResponse(Event event) {
        return new EventResponse(event.getEventId(), event.getGroupId(), event.getCreatedBy(),
                event.getTitle(), event.getDescription(), event.getLocation(), event.getStartDateTime(),
                event.getEndDateTime(), event.getStatus(), event.getCreatedAt(), event.getUpdatedAt(),
                event.getTimeZone(), event.getRsvpDeadline(), event.getRecurrenceRule(),
                event.getRecurrenceCount(), event.reminderOffsetsList());
    }
}
