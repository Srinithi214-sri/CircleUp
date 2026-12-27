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
import java.time.Instant;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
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

    @Autowired
    public EventService(EventRepository eventRepository,
                        EventRSVPRepository rsvpRepository,
                        CurrentUserProvider currentUserProvider,
                        GroupMembershipVerifier groupMembershipVerifier,
                        EventCache eventCache,
                        EventNotifier eventNotifier,
                        @Autowired(required = false) EventPollPublisher pollPublisher) {
        this.eventRepository = eventRepository;
        this.rsvpRepository = rsvpRepository;
        this.currentUserProvider = currentUserProvider;
        this.groupMembershipVerifier = groupMembershipVerifier;
        this.eventCache = eventCache;
        this.eventNotifier = eventNotifier;
        this.pollPublisher = pollPublisher;
    }

    public EventService(EventRepository eventRepository,
                        EventRSVPRepository rsvpRepository,
                        CurrentUserProvider currentUserProvider,
                        GroupMembershipVerifier groupMembershipVerifier,
                        EventCache eventCache,
                        EventNotifier eventNotifier) {
        this(eventRepository, rsvpRepository, currentUserProvider, groupMembershipVerifier,
                eventCache, eventNotifier, null);
    }

    @Transactional
    public EventResponse createEvent(UUID groupId, CreateEventRequest request) {
        validateDateRange(request.getStartDateTime(), request.getEndDateTime());
        if (!request.getStartDateTime().isAfter(Instant.now())) {
            throw new InvalidEventDateException("Start date and time must be in the future");
        }
        UUID creatorId = currentUserProvider.currentUserId();
        requireGroupMember(groupId, creatorId);

        Event event = Event.create(groupId, creatorId, request.getTitle(), request.getDescription(),
                request.getLocation(), request.getStartDateTime(), request.getEndDateTime());
        EventRsvp creatorRsvp = EventRsvp.create(event, creatorId, RsvpStatus.YES);
        event.addRsvp(creatorRsvp);
        Event saved = eventRepository.saveAndFlush(event);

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
        // EV-002: Verify group membership BEFORE reading cache or database.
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
        // EV-002: Always authorize against groupId before returning cached or DB data.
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

    @Transactional
    public EventResponse updateEvent(UUID eventId, UpdateEventRequest request) {
        Event event = eventRepository.findByIdForUpdate(eventId)
                .orElseThrow(() -> new EventNotFoundException(eventId));
        UUID userId = currentUserProvider.currentUserId();
        requireCreator(event, userId);
        // Policy: a removed member cannot modify events in a group they no longer belong to.
        requireGroupMember(event.getGroupId(), userId);

        if (event.getStatus() == EventStatus.CANCELLED) {
            throw new EventAlreadyCancelledException();
        }
        if (event.getStatus() == EventStatus.COMPLETED) {
            throw new InvalidEventStateException("Completed events cannot be modified");
        }

        validateDateRange(request.getStartDateTime(), request.getEndDateTime());
        if (!request.getStartDateTime().equals(event.getStartDateTime())
                && !request.getStartDateTime().isAfter(Instant.now())) {
            throw new InvalidEventDateException("Rescheduled start date and time must be in the future");
        }

        EventStatus previousStatus = event.getStatus();
        event.update(request.getTitle(), request.getDescription(), request.getLocation(),
                request.getStartDateTime(), request.getEndDateTime(), request.getStatus());
        // EV-004: Flush so Hibernate executes @PreUpdate and returns the exact persisted updatedAt.
        Event saved = eventRepository.saveAndFlush(event);
        eventCache.invalidateEventAndGroupAfterCommit(eventId, saved.getGroupId());

        // Only the transition to CANCELLED notifies the circle.
        if (previousStatus != EventStatus.CANCELLED && saved.getStatus() == EventStatus.CANCELLED) {
            eventNotifier.eventCancelledAfterCommit(saved);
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
        eventRepository.delete(event);
        eventCache.invalidateDeletedEventAfterCommit(eventId, groupId);
        // A cancelled event was already announced, and a completed one is over: only a planned one is news.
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
                event.getEndDateTime(), event.getStatus(), event.getCreatedAt(), event.getUpdatedAt());
    }
}
