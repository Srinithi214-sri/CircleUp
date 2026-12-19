package com.example.circleup.model;


import java.time.LocalDate;
import java.util.HashSet;
import java.util.Set;
import java.util.UUID;

import jakarta.persistence.CollectionTable;
import jakarta.persistence.Column;
import jakarta.persistence.ElementCollection;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

//@Getter/@Setter instead of @Data: the equals/hashCode that @Data generates cause trouble on JPA entities
@Entity
@Table(name = "groups")
@Getter
@Setter
@NoArgsConstructor
public class Groups {
    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID groupId;

    @Column(nullable = false, length = 100)
    private String groupName;

    @Column(length = 500)
    private String groupDescription;

    //Ids of users in authentication-service. They live in another database, so there is no foreign key.
    @Column(nullable = false)
    private UUID groupOwnerId;

    //Stored in its own table, one row per (group_id, user_id)
    @ElementCollection
    @CollectionTable(name = "group_members", joinColumns = @JoinColumn(name = "group_id"))
    @Column(name = "user_id", nullable = false)
    private Set<UUID> groupMembers = new HashSet<>();

    @Column(nullable = false, updatable = false)
    private LocalDate createdAt;
}
