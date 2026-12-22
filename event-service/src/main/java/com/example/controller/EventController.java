package com.example.controller;

import com.example.dto.EventRequest;
import com.example.dto.EventResponse;
import com.example.response.ApiResponse;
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
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequiredArgsConstructor
public class EventController {
    private final EventService eventService;

    @PostMapping("/groups/{groupId}/events")
    public ResponseEntity<ApiResponse<EventResponse>> createEvent(
            @PathVariable UUID groupId, @Valid @RequestBody EventRequest request) {
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(ApiResponse.success("Event created successfully", eventService.createEvent(groupId, request)));
    }

    @GetMapping("/groups/{groupId}/events")
    public ResponseEntity<ApiResponse<List<EventResponse>>> getGroupEvents(@PathVariable UUID groupId) {
        return ResponseEntity.ok(ApiResponse.success("Group events retrieved successfully",
                eventService.getEventsByGroup(groupId)));
    }

    @GetMapping("/events/my-events")
    public ResponseEntity<ApiResponse<List<EventResponse>>> getMyEvents() {
        return ResponseEntity.ok(ApiResponse.success("Your events retrieved successfully", eventService.getMyEvents()));
    }

    @GetMapping("/events/{eventId}")
    public ResponseEntity<ApiResponse<EventResponse>> getEvent(@PathVariable UUID eventId) {
        return ResponseEntity.ok(ApiResponse.success("Event retrieved successfully", eventService.getEventById(eventId)));
    }

    @PutMapping("/events/{eventId}")
    public ResponseEntity<ApiResponse<EventResponse>> updateEvent(
            @PathVariable UUID eventId, @Valid @RequestBody EventRequest request) {
        return ResponseEntity.ok(ApiResponse.success("Event updated successfully",
                eventService.updateEvent(eventId, request)));
    }

    @DeleteMapping("/events/{eventId}")
    public ResponseEntity<Void> deleteEvent(@PathVariable UUID eventId) {
        eventService.deleteEvent(eventId);
        return ResponseEntity.noContent().build();
    }
}
