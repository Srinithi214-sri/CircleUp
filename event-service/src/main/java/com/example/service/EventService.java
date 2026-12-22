package com.example.service;

import com.example.dto.EventRequest;
import com.example.dto.EventResponse;
import com.example.entity.Event;
import com.example.entity.EventRsvp;
import com.example.entity.RsvpStatus;
import com.example.exception.EventNotFoundException;
import com.example.exception.InvalidEventDateException;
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

    @Transactional
    public EventResponse createEvent(UUID groupId, EventRequest request) {
        validateDateRange(request.getStartDateTime(), request.getEndDateTime());
        if (!request.getStartDateTime().isAfter(LocalDateTime.now())) {
            throw new InvalidEventDateException("Start date and time must be in the future");
        }
        UUID creatorId = currentUserProvider.currentUserId();
        Event event = Event.create(groupId, creatorId, request.getTitle(), request.getDescription(),
                request.getLocation(), request.getStartDateTime(), request.getEndDateTime());
        Event saved = eventRepository.save(event);
        EventRsvp creatorRsvp = EventRsvp.create(saved, creatorId, RsvpStatus.YES);
        saved.addRsvp(creatorRsvp);
        rsvpRepository.save(creatorRsvp);
        return toResponse(saved);
    }

    @Transactional(readOnly = true)
    public List<EventResponse> getEventsByGroup(UUID groupId) {
        return eventRepository.findAllByGroupIdOrderByStartDateTimeAsc(groupId).stream().map(this::toResponse).toList();
    }

    @Transactional(readOnly = true)
    public EventResponse getEventById(UUID eventId) {
        return toResponse(findEvent(eventId));
    }

    @Transactional
    public EventResponse updateEvent(UUID eventId, EventRequest request) {
        Event event = findEvent(eventId);
        requireCreator(event);
        validateDateRange(request.getStartDateTime(), request.getEndDateTime());
        event.update(request.getTitle(), request.getDescription(), request.getLocation(),
                request.getStartDateTime(), request.getEndDateTime(), request.getStatus());
        return toResponse(event);
    }

    @Transactional
    public void deleteEvent(UUID eventId) {
        Event event = findEvent(eventId);
        requireCreator(event);
        eventRepository.delete(event);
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
