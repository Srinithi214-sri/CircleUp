package com.example.service;

import com.example.dto.EventRequest;
import com.example.dto.EventResponse;
import com.example.cache.EventCache;
import com.example.entity.Event;
import com.example.entity.EventRsvp;
import com.example.entity.EventStatus;
import com.example.entity.RsvpStatus;
import com.example.exception.EventNotFoundException;
import com.example.exception.InvalidEventDateException;
import com.example.exception.UserNotGroupMemberException;
import com.example.exception.UnauthorizedEventOperationException;
import com.example.repository.EventRepository;
import com.example.repository.EventRSVPRepository;
import com.example.security.CurrentUserProvider;
import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class EventService {
    private final EventRepository eventRepository;
    private final EventRSVPRepository rsvpRepository;
    private final CurrentUserProvider currentUserProvider;
    private final GroupMembershipVerifier groupMembershipVerifier;
    private final EventCache eventCache;
    private final EventNotifier eventNotifier;

    @Transactional
    public EventResponse createEvent(UUID groupId, EventRequest request) {
        // Preserve existing validation and creator RSVP behavior before invalidating the group list.
        validateDateRange(request.getStartDateTime(), request.getEndDateTime());
        if (!request.getStartDateTime().isAfter(LocalDateTime.now())) {
            throw new InvalidEventDateException("Start date and time must be in the future");
        }
        UUID creatorId = currentUserProvider.currentUserId();
        if (!groupMembershipVerifier.isMember(groupId, creatorId)) {
            throw new UserNotGroupMemberException(groupId);
        }
        Event event = Event.create(groupId, creatorId, request.getTitle(), request.getDescription(),
                request.getLocation(), request.getStartDateTime(), request.getEndDateTime());
        Event saved = eventRepository.save(event);
        EventRsvp creatorRsvp = EventRsvp.create(saved, creatorId, RsvpStatus.YES);
        saved.addRsvp(creatorRsvp);
        rsvpRepository.save(creatorRsvp);
        eventCache.invalidateGroupEventsAfterCommit(groupId);
        eventNotifier.eventCreatedAfterCommit(saved);
        return toResponse(saved);
    }

    @Transactional(readOnly = true)
    public List<EventResponse> getEventsByGroup(UUID groupId) {
        // Members only, checked before the cache: the cached list is shared by everyone who asks.
        requireMember(groupId);
        // Return the cached list when present; otherwise load and cache the PostgreSQL result.
        return eventCache.getGroupEvents(groupId).orElseGet(() -> {
            List<EventResponse> events = eventRepository.findAllByGroupIdOrderByStartDateTimeAsc(groupId)
                    .stream().map(this::toResponse).toList();
            eventCache.cacheGroupEvents(groupId, events);
            return events;
        });
    }

    @Transactional(readOnly = true)
    public EventResponse getEventById(UUID eventId) {
        // Use cache-aside lookup and never cache a missing event result.
        EventResponse event = eventCache.getEvent(eventId).orElseGet(() -> {
            EventResponse loaded = toResponse(findEvent(eventId));
            eventCache.cacheEvent(eventId, loaded);
            return loaded;
        });
        // Checked for cached events too: only members of the event's group may see it.
        requireMember(event.groupId());
        return event;
    }

    @Transactional
    public EventResponse updateEvent(UUID eventId, EventRequest request) {
        // Update the managed database entity, then clear its cached views after commit.
        Event event = findEvent(eventId);
        requireCreator(event);
        validateDateRange(request.getStartDateTime(), request.getEndDateTime());
        boolean wasCancelled = event.getStatus() == EventStatus.CANCELLED;
        event.update(request.getTitle(), request.getDescription(), request.getLocation(),
                request.getStartDateTime(), request.getEndDateTime(), request.getStatus());
        eventCache.invalidateEventAndGroupAfterCommit(eventId, event.getGroupId());
        // Only the change to CANCELLED is announced; saving a cancelled event again is not
        if (!wasCancelled && event.getStatus() == EventStatus.CANCELLED) {
            eventNotifier.eventCancelledAfterCommit(event);
        }
        return toResponse(event);
    }

    @Transactional
    public void deleteEvent(UUID eventId) {
        // Delete the database event and invalidate its cached details, list, and RSVP counts.
        Event event = findEvent(eventId);
        requireCreator(event);
        eventRepository.delete(event);
        eventCache.invalidateDeletedEventAfterCommit(eventId, event.getGroupId());
    }

    @Transactional(readOnly = true)
    public List<EventResponse> getMyEvents() {
        return eventRepository.findAllByCreatedBy(currentUserProvider.currentUserId()).stream()
                .map(this::toResponse).toList();
    }

    @Transactional(readOnly = true)
    public Event requireEvent(UUID eventId) {
        return findEvent(eventId);
    }

    private Event findEvent(UUID eventId) {
        return eventRepository.findById(eventId).orElseThrow(() -> new EventNotFoundException(eventId));
    }

    void requireMember(UUID groupId) {
        if (!groupMembershipVerifier.isMember(groupId, currentUserProvider.currentUserId())) {
            throw new UnauthorizedEventOperationException("Only members of the group can see its events");
        }
    }

    private void requireCreator(Event event) {
        if (!event.getCreatedBy().equals(currentUserProvider.currentUserId())) {
            throw new UnauthorizedEventOperationException("Only the event creator can modify this event");
        }
    }

    private void validateDateRange(LocalDateTime start, LocalDateTime end) {
        if (start == null || end == null || !end.isAfter(start)) {
            throw new InvalidEventDateException("End date and time must be after start date and time");
        }
    }

    private EventResponse toResponse(Event event) {
        return new EventResponse(event.getEventId(), event.getGroupId(), event.getCreatedBy(),
                event.getTitle(), event.getDescription(), event.getLocation(), event.getStartDateTime(),
                event.getEndDateTime(), event.getStatus(), event.getCreatedAt(), event.getUpdatedAt());
    }
}
