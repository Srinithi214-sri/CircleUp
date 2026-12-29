package com.example.circleup.dto;

import java.util.Set;
import java.util.UUID;

import com.example.circleup.model.NotificationPreferences;

public record PreferencesResponse(Set<String> disabledTypes, Set<UUID> mutedGroupIds) {

    //Copies, because the originals can only be read while the database transaction is open
    public static PreferencesResponse from(NotificationPreferences preferences) {
        return new PreferencesResponse(
                Set.copyOf(preferences.getDisabledTypes()), Set.copyOf(preferences.getMutedGroupIds()));
    }
}
