package com.example.circleup.service;

import java.util.Set;
import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.example.circleup.dto.PreferencesResponse;
import com.example.circleup.model.NotificationPreferences;
import com.example.circleup.repository.NotificationPreferencesRepository;

@Service
public class PreferencesService {

    private final NotificationPreferencesRepository repository;

    public PreferencesService(NotificationPreferencesRepository repository) {
        this.repository = repository;
    }

    @Transactional(readOnly = true)
    public PreferencesResponse get(UUID userId) {
        return PreferencesResponse.from(
                repository.findById(userId).orElseGet(() -> new NotificationPreferences(userId)));
    }

    @Transactional
    public PreferencesResponse setDisabledTypes(UUID userId, Set<String> types) {
        NotificationPreferences preferences = findOrCreate(userId);
        preferences.getDisabledTypes().retainAll(types);
        preferences.getDisabledTypes().addAll(types);
        return PreferencesResponse.from(preferences);
    }

    //Muting twice, or unmuting something that isn't muted, changes nothing
    @Transactional
    public void setMuted(UUID userId, UUID groupId, boolean muted) {
        Set<UUID> mutedGroupIds = findOrCreate(userId).getMutedGroupIds();
        if (muted) {
            mutedGroupIds.add(groupId);
        } else {
            mutedGroupIds.remove(groupId);
        }
    }

    private NotificationPreferences findOrCreate(UUID userId) {
        return repository.findById(userId)
                .orElseGet(() -> repository.save(new NotificationPreferences(userId)));
    }
}
