package com.circleup.location_service.controller;

import java.util.List;
import java.util.UUID;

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

import com.circleup.location_service.dto.LiveLocationResponse;
import com.circleup.location_service.dto.LocationSharingResponse;
import com.circleup.location_service.dto.StartLocationSharingRequest;
import com.circleup.location_service.dto.UpdateLiveLocationRequest;
import com.circleup.location_service.service.GroupAuthorization;
import com.circleup.location_service.service.LiveLocationService;

import jakarta.validation.Valid;

/**
 * Live location sharing. The user is always the authenticated caller (CurrentUserProvider, from the
 * JWT), never a value from the request, so nobody can act on another user's session. Starting,
 * updating and viewing require membership of the group (GroupAuthorization); stopping does not, so
 * a user removed from a group can still stop their own sharing.
 */
@RestController
@RequestMapping("/api/locations/live")
public class LiveLocationController {

    private final LiveLocationService liveLocationService;
    private final CurrentUserProvider currentUser;
    private final GroupAuthorization groupAuthorization;

    public LiveLocationController(
            LiveLocationService liveLocationService,
            CurrentUserProvider currentUser,
            GroupAuthorization groupAuthorization) {
        this.liveLocationService = liveLocationService;
        this.currentUser = currentUser;
        this.groupAuthorization = groupAuthorization;
    }

    @PostMapping("/sessions")
    public ResponseEntity<LocationSharingResponse> startSharing(@Valid @RequestBody StartLocationSharingRequest request) {
        UUID userId = currentUser.requireUserId();
        groupAuthorization.requireMember(request.groupId(), userId, currentUser.requireToken());

        LocationSharingResponse session =
                liveLocationService.startSharing(userId, request.groupId(), request.durationMinutes());
        return ResponseEntity.status(HttpStatus.CREATED).body(session);
    }

    // Membership is checked on every update, so a user removed from the group stops being visible
    @PutMapping
    public LiveLocationResponse updateLocation(@Valid @RequestBody UpdateLiveLocationRequest request) {
        UUID userId = currentUser.requireUserId();
        groupAuthorization.requireMember(request.groupId(), userId, currentUser.requireToken());

        return liveLocationService.updateLocation(userId, request.groupId(), request.latitude(), request.longitude());
    }

    // No membership check: a user can always stop their own sharing
    @DeleteMapping("/sessions/{groupId}")
    public ResponseEntity<Void> stopSharing(@PathVariable UUID groupId) {
        liveLocationService.stopSharing(currentUser.requireUserId(), groupId);
        return ResponseEntity.noContent().build();
    }

    @GetMapping("/groups/{groupId}")
    public List<LiveLocationResponse> getActiveGroupLocations(@PathVariable UUID groupId) {
        groupAuthorization.requireMember(groupId, currentUser.requireUserId(), currentUser.requireToken());
        return liveLocationService.getActiveGroupLocations(groupId);
    }
}
