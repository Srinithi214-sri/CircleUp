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
import jakarta.persistence.Index;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

//One row per person in a group, with their role.
//userId belongs to authentication-service's database, so there is no foreign key for it.
@Entity
@Table(name = "group_memberships",
        //The same person cannot be in the same group twice
        uniqueConstraints = @UniqueConstraint(columnNames = {"group_id", "user_id"}),
        //Makes "which groups is this user in?" fast
        indexes = @Index(columnList = "user_id"))
@Getter
@Setter
@NoArgsConstructor
public class GroupMember {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    //LAZY: the group is only loaded from the database if someone asks for it
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "group_id", nullable = false, updatable = false)
    private Groups group;

    @Column(name = "user_id", nullable = false, updatable = false)
    private UUID userId;

    //Copied from the "name" in their token when they joined, so the member list can show names
    //without asking authentication-service. It does not change if they change their name later.
    @Column(length = 100)
    private String displayName;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 10)
    private GroupRole role;

    @Column(nullable = false, updatable = false)
    private Instant joinedAt;

    public GroupMember(Groups group, UUID userId, String displayName, GroupRole role) {
        this.group = group;
        this.userId = userId;
        this.displayName = displayName;
        this.role = role;
        this.joinedAt = Instant.now();
    }
}
