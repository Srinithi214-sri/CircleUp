package com.example.service;

import com.example.dto.EventRequest;
import com.example.dto.EventResponse;
import com.example.entity.Event;
import com.example.entity.EventStatus;
import com.example.exception.EventCompletedException;
import com.example.exception.EventNotFoundException;
import com.example.repository.EventRepository;
import com.example.repository.EventRsvpRepository;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class EventService {
    private final EventRepository eventRepository;
    private final EventRsvpRepository eventRsvpRepository;

    @Transactional
    public EventResponse createEvent(EventRequest request) {
        Event event = Event.builder()
                .groupId(request.getGroupId())
                .title(request.getTitle())
                .description(request.getDescription())
                .place(request.getPlace())
                .eventTime(request.getEventTime())
                .build();

        Event savedEvent = eventRepository.save(event);
        return new EventResponse(
                savedEvent.getEventId(),
                savedEvent.getGroupId(),
                savedEvent.getTitle(),
                savedEvent.getDescription(),
                savedEvent.getPlace(),
                savedEvent.getEventTime(),
                savedEvent.getStatus(),
                savedEvent.getCreatedAt(),
                savedEvent.getUpdatedAt());
    }

    // One group's events, soonest first. (Listing every group's events would show them to non-members.)
    @Transactional(readOnly = true)
    public List<EventResponse> getEventsForGroup(UUID groupId) {
        return eventRepository.findByGroupIdOrderByEventTimeAsc(groupId).stream()
                .map(this::toResponse)
                .toList();
    }

    // The group was deleted in group-service, so its events (and their RSVPs) point at nothing any more.
    // Returns how many events were deleted.
    @Transactional
    public int deleteForGroup(UUID groupId) {
        eventRsvpRepository.deleteByGroupId(groupId);
        return eventRepository.deleteByGroupId(groupId);
    }

    @Transactional(readOnly = true)
    public EventResponse getEventById(UUID eventId) {
        return toResponse(findEvent(eventId));
    }

    @Transactional
    public EventResponse updateEvent(UUID eventId, EventRequest request) {
        Event event = findEvent(eventId);
        event.update(request.getGroupId(), request.getTitle(), request.getDescription(),
                request.getPlace(), request.getEventTime(), request.getStatus());
        return toResponse(eventRepository.save(event));
    }

    @Transactional
    public void deleteEvent(UUID eventId) {
        eventRepository.delete(findEvent(eventId));
    }

    @Transactional(readOnly = true)
    public Event getEventForRsvp(UUID eventId) {
        Event event = findEvent(eventId);
        if (event.getStatus() == EventStatus.COMPLETED) {
            throw new EventCompletedException(eventId);
        }
        return event;
    }

    private Event findEvent(UUID eventId) {
        return eventRepository.findEventByEventId(eventId)
                .orElseThrow(() -> new EventNotFoundException(eventId));
    }

    private EventResponse toResponse(Event event) {
        return new EventResponse(event.getEventId(), event.getGroupId(), event.getTitle(),
                event.getDescription(), event.getPlace(), event.getEventTime(), event.getStatus(),
                event.getCreatedAt(), event.getUpdatedAt());
    }
}
