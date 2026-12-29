package com.example.circleup.model;

import java.time.Instant;
import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

//One row per user who is notified, so each of them can mark it as read separately.
//The other ids belong to other services' databases, so there are no foreign keys.
@Entity
@Table(name = "notifications", indexes = @Index(columnList = "recipient_id, created_at"))
@Getter
@Setter
@NoArgsConstructor
public class Notification {
    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    //Who sees it
    @Column(name = "recipient_id", nullable = false, updatable = false)
    private UUID recipientId;

    //Who caused it
    @Column(nullable = false, updatable = false)
    private UUID senderId;

    @Column(nullable = false, updatable = false)
    private UUID groupId;

    //EVENT, EXPENSE, PAYMENT or CHAT (see notification.proto), or GROUP (see GroupChangeNotifier)
    @Column(nullable = false, updatable = false, length = 50)
    private String type;

    @Column(nullable = false, updatable = false, length = 500)
    private String message;

    //The event or expense it is about, if there is one
    @Column(updatable = false)
    private UUID referenceId;

    @Column(name = "is_read", nullable = false)
    private boolean read;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;
}
