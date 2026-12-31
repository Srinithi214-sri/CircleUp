package com.example.controller;

import com.example.dto.RSVPListResponse;
import com.example.dto.RSVPRequest;
import com.example.dto.RSVPResponse;
import com.example.response.ApiResponse;
import com.example.service.EventRSVPService;
import jakarta.validation.Valid;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequiredArgsConstructor
public class EventRSVPController {
    private final EventRSVPService rsvpService;

    @PutMapping("/events/{eventId}/rsvp")
    public ResponseEntity<ApiResponse<RSVPResponse>> submitRsvp(
            @PathVariable UUID eventId, @Valid @RequestBody RSVPRequest request) {
        return ResponseEntity.ok(ApiResponse.success("RSVP saved successfully",
                rsvpService.submit(eventId, request.status())));
    }

    @GetMapping("/events/{eventId}/rsvps")
    public ResponseEntity<ApiResponse<RSVPListResponse>> getPoll(@PathVariable UUID eventId) {
        return ResponseEntity.ok(ApiResponse.success("RSVP poll retrieved successfully", rsvpService.getPoll(eventId)));
    }

    @GetMapping("/events/{eventId}/rsvps/{userId}")
    public ResponseEntity<ApiResponse<RSVPResponse>> getMemberRsvp(
            @PathVariable UUID eventId, @PathVariable UUID userId) {
        return ResponseEntity.ok(ApiResponse.success("RSVP retrieved successfully",
                rsvpService.getMemberRsvp(eventId, userId)));
    }
}
