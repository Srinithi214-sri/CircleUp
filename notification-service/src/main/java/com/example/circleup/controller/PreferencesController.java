package com.example.circleup.controller;

import java.util.UUID;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import com.example.circleup.config.CurrentUser;
import com.example.circleup.dto.DisabledTypesRequest;
import com.example.circleup.dto.PreferencesResponse;
import com.example.circleup.service.PreferencesService;

import jakarta.validation.Valid;

//The logged-in user's own notification settings
@RestController
@RequestMapping("/notifications/preferences")
public class PreferencesController {

    private final PreferencesService preferencesService;

    public PreferencesController(PreferencesService preferencesService) {
        this.preferencesService = preferencesService;
    }

    @GetMapping
    public PreferencesResponse getPreferences() {
        return preferencesService.get(CurrentUser.id());
    }

    @PutMapping("/disabled-types")
    public PreferencesResponse setDisabledTypes(@Valid @RequestBody DisabledTypesRequest request) {
        return preferencesService.setDisabledTypes(CurrentUser.id(), request.disabledTypes());
    }

    @PutMapping("/muted-groups/{groupId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void mute(@PathVariable UUID groupId) {
        preferencesService.setMuted(CurrentUser.id(), groupId, true);
    }

    @DeleteMapping("/muted-groups/{groupId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void unmute(@PathVariable UUID groupId) {
        preferencesService.setMuted(CurrentUser.id(), groupId, false);
    }
}
