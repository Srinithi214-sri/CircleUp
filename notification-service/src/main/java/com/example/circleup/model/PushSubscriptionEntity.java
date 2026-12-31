package com.example.circleup.model;

import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

//One browser that asked for pop-ups. A user has one row per browser they turned them on in.
@Entity
@Table(name = "push_subscriptions", indexes = @Index(columnList = "user_id"))
@Getter
@Setter
@NoArgsConstructor
public class PushSubscriptionEntity {
    @Id
    private UUID id;

    @Column(name = "user_id", nullable = false)
    private UUID userId;

    //The browser's own private address at its push server. Whoever knows it can try to reach the browser,
    //so it is never logged or sent back.
    @Column(nullable = false, unique = true, length = 1000)
    private String endpoint;

    //The browser's keys: messages are encrypted with them, so the push server can't read them
    @Column(nullable = false, length = 200)
    private String p256dh;

    @Column(nullable = false, length = 100)
    private String auth;
}
