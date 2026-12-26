package com.example.circleup.model;

import java.time.Instant;
import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

//A personal invite to one group, for one email address or phone number.
//
//The link holds a random token; only its SHA-256 hash is stored, like a password. Someone who reads the
//database cannot rebuild the links, and the token itself is only ever in the email or message.
//An invite is used once (acceptedAt), runs out at expiresAt, and is deleted when cancelled.
@Entity
@Table(name = "group_invites")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class GroupInvite {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID inviteId;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "group_id", nullable = false, updatable = false)
    private Groups group;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 10, updatable = false)
    private InviteChannel channel;

    //A lowercase email address, or a phone number such as +919876543210
    @Column(nullable = false, length = 254, updatable = false)
    private String recipient;

    @Column(nullable = false, unique = true, length = 64, updatable = false)
    private String tokenHash;

    @Column(nullable = false, updatable = false)
    private UUID invitedBy;

    @Column(length = 100, updatable = false)
    private String invitedByName;

    @Column(nullable = false, updatable = false)
    private Instant createdAt;

    @Column(nullable = false, updatable = false)
    private Instant expiresAt;

    private Instant acceptedAt;

    private UUID acceptedBy;

    public GroupInvite(Groups group, InviteChannel channel, String recipient, String tokenHash,
                       UUID invitedBy, String invitedByName, Instant createdAt, Instant expiresAt) {
        this.group = group;
        this.channel = channel;
        this.recipient = recipient;
        this.tokenHash = tokenHash;
        this.invitedBy = invitedBy;
        this.invitedByName = invitedByName;
        this.createdAt = createdAt;
        this.expiresAt = expiresAt;
    }

    public boolean isAccepted() {
        return acceptedAt != null;
    }

    public boolean isExpired(Instant now) {
        return !now.isBefore(expiresAt);
    }

    public void accept(UUID userId, Instant now) {
        acceptedBy = userId;
        acceptedAt = now;
    }
}
