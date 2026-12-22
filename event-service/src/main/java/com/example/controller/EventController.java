package com.example.controller;

import com.example.client.GroupAccess;
import com.example.client.GroupNotifier;
import com.example.config.CurrentUser;
import com.example.dto.EventRequest;
import com.example.dto.EventResponse;
import com.example.service.EventService;
import jakarta.validation.Valid;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

// Only members of a group can see or change its events: every method asks group-service first (GroupAccess).
// The checks are here, not in EventService, so no database transaction is held open while waiting for group-service.
@RestController
@RequestMapping("/events")
@RequiredArgsConstructor
public class EventController {
    private final EventService eventService;
    private final GroupAccess groupAccess;
    private final GroupNotifier groupNotifier;

    @PostMapping
    public ResponseEntity<EventResponse> createEvent(
            @Valid @RequestBody EventRequest request) {
        groupAccess.requireMember(request.getGroupId());
        EventResponse response = eventService.createEvent(request);
        // After the save, so nobody is told about an event that failed to save
        groupNotifier.notifyGroup(response.getGroupId(),
                CurrentUser.name() + " created an event: " + response.getTitle(), response.getEventId());
        return ResponseEntity
                .status(HttpStatus.CREATED)
                .body(response);
    }

    // GET /events?groupId=...
    @GetMapping
    public ResponseEntity<List<EventResponse>> getGroupEvents(@RequestParam UUID groupId) {
        groupAccess.requireMember(groupId);
        return ResponseEntity.ok(eventService.getEventsForGroup(groupId));
    }

    @GetMapping("/{eventId}")
    public ResponseEntity<EventResponse> getEventById(@PathVariable UUID eventId) {
        EventResponse event = eventService.getEventById(eventId);
        groupAccess.requireMember(event.getGroupId());
        return ResponseEntity.ok(event);
    }

    @PutMapping("/{eventId}")
    public ResponseEntity<EventResponse> updateEvent(
            @PathVariable UUID eventId,
            @Valid @RequestBody EventRequest request) {
        UUID currentGroup = eventService.getEventById(eventId).getGroupId();
        groupAccess.requireMember(currentGroup);
        // Moving the event to another group: the user must be in that one too
        if (!currentGroup.equals(request.getGroupId())) {
            groupAccess.requireMember(request.getGroupId());
        }
        return ResponseEntity.ok(eventService.updateEvent(eventId, request));
    }

    @DeleteMapping("/{eventId}")
    public ResponseEntity<Void> deleteEvent(@PathVariable UUID eventId) {
        groupAccess.requireMember(eventService.getEventById(eventId).getGroupId());
        eventService.deleteEvent(eventId);
        return ResponseEntity.noContent().build();
    }
}
