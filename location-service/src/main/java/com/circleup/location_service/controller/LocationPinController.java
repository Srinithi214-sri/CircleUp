package com.circleup.location_service.controller;

import java.util.List;
import java.util.UUID;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.circleup.location_service.dto.CreateLocationPinRequest;
import com.circleup.location_service.dto.LocationPinResponse;
import com.circleup.location_service.service.GroupAuthorization;
import com.circleup.location_service.service.LocationPinService;

import jakarta.validation.Valid;

/**
 * One-time location pins. The user is always the authenticated caller (CurrentUserProvider, from the
 * JWT), never a value from the request. Creating and viewing require membership of the group.
 */
@RestController
@RequestMapping("/api/locations/pins")
public class LocationPinController {

    private final LocationPinService locationPinService;
    private final CurrentUserProvider currentUser;
    private final GroupAuthorization groupAuthorization;

    public LocationPinController(
            LocationPinService locationPinService,
            CurrentUserProvider currentUser,
            GroupAuthorization groupAuthorization) {
        this.locationPinService = locationPinService;
        this.currentUser = currentUser;
        this.groupAuthorization = groupAuthorization;
    }

    @PostMapping
    public ResponseEntity<LocationPinResponse> createPin(@Valid @RequestBody CreateLocationPinRequest request) {
        UUID userId = currentUser.requireUserId();
        groupAuthorization.requireMember(request.groupId(), userId, currentUser.requireToken());

        LocationPinResponse pin =
                locationPinService.createPin(userId, request.groupId(), request.latitude(), request.longitude());
        return ResponseEntity.status(HttpStatus.CREATED).body(pin);
    }

    @GetMapping("/groups/{groupId}")
    public List<LocationPinResponse> getActivePins(@PathVariable UUID groupId) {
        groupAuthorization.requireMember(groupId, currentUser.requireUserId(), currentUser.requireToken());
        return locationPinService.getActivePins(groupId);
    }
}
