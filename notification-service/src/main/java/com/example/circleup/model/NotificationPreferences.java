package com.example.circleup.model;

import java.util.HashSet;
import java.util.Set;
import java.util.UUID;

import jakarta.persistence.CollectionTable;
import jakarta.persistence.Column;
import jakarta.persistence.ElementCollection;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.NoArgsConstructor;

//What one user doesn't want to be bothered with. No row means the defaults: every type on, nothing muted.
@Entity
@Table(name = "notification_preferences")
@Getter
@NoArgsConstructor
public class NotificationPreferences {
    @Id
    @Column(name = "user_id")
    private UUID userId;

    //EVENT, EXPENSE, PAYMENT, CHAT, GROUP or CALL: turned-off types are skipped (and CALL stops ringing/call push).
    //The types they turned off, not the ones left on, so a type added later is on for everyone.
    @ElementCollection
    @CollectionTable(name = "disabled_notification_types", joinColumns = @JoinColumn(name = "user_id"))
    @Column(name = "type", nullable = false, length = 50)
    private Set<String> disabledTypes = new HashSet<>();

    //Muted circles still fill the list, but the frontend keeps them out of the bell's number
    @ElementCollection
    @CollectionTable(name = "muted_groups", joinColumns = @JoinColumn(name = "user_id"))
    @Column(name = "group_id", nullable = false)
    private Set<UUID> mutedGroupIds = new HashSet<>();

    public NotificationPreferences(UUID userId) {
        this.userId = userId;
    }
}
