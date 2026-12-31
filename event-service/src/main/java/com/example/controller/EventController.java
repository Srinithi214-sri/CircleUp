package com.example.controller;

import com.example.dto.CreateEventRequest;
import com.example.dto.EventResponse;
import com.example.dto.PageResponse;
import com.example.dto.UpdateEventRequest;
import com.example.response.ApiResponse;
import com.example.service.EventService;
import com.example.service.EventTimeZoneSupport.EventOccurrence;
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
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequiredArgsConstructor
public class EventController {
    private final EventService eventService;

    @PostMapping("/groups/{groupId}/events")
    public ResponseEntity<ApiResponse<EventResponse>> createEvent(
            @PathVariable UUID groupId, @Valid @RequestBody CreateEventRequest request) {
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(ApiResponse.success("Event created successfully", eventService.createEvent(groupId, request)));
    }

    @GetMapping("/groups/{groupId}/events")
    public ResponseEntity<ApiResponse<PageResponse<EventResponse>>> getGroupEvents(
            @PathVariable UUID groupId,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size) {
        return ResponseEntity.ok(ApiResponse.success("Group events retrieved successfully",
                eventService.getEventsByGroup(groupId, page, size)));
    }

    @GetMapping("/events/my-events")
    public ResponseEntity<ApiResponse<PageResponse<EventResponse>>> getMyEvents(
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size) {
        return ResponseEntity.ok(ApiResponse.success("Your events retrieved successfully",
                eventService.getMyEvents(page, size)));
    }

    @GetMapping({"/events/{eventId}", "/api/events/{eventId}"})
    public ResponseEntity<ApiResponse<EventResponse>> getEvent(@PathVariable UUID eventId) {
        return ResponseEntity.ok(ApiResponse.success("Event retrieved successfully", eventService.getEventById(eventId)));
    }

    @GetMapping("/events/{eventId}/occurrences")
    public ResponseEntity<ApiResponse<List<EventOccurrence>>> getOccurrences(
            @PathVariable UUID eventId,
            @RequestParam(defaultValue = "5") int count) {
        return ResponseEntity.ok(ApiResponse.success("Event occurrences retrieved successfully",
                eventService.getOccurrences(eventId, count)));
    }

    @PutMapping({"/events/{eventId}", "/api/events/{eventId}"})
    public ResponseEntity<ApiResponse<EventResponse>> updateEvent(
            @PathVariable UUID eventId, @Valid @RequestBody UpdateEventRequest request) {
        return ResponseEntity.ok(ApiResponse.success("Event updated successfully",
                eventService.updateEvent(eventId, request)));
    }

    @DeleteMapping("/events/{eventId}")
    public ResponseEntity<Void> deleteEvent(@PathVariable UUID eventId) {
        eventService.deleteEvent(eventId);
        return ResponseEntity.noContent().build();
    }
}
