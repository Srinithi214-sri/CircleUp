package com.example.circleup.model;

import java.time.LocalDate;
import java.util.HashSet;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

import jakarta.persistence.CascadeType;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.OneToMany;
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

    //People need this code to join. Only the owner and admins can see it.
    @Column(nullable = false, unique = true, length = 16)
    private String inviteCode;

    //The rows in group_memberships that point at this group ("mappedBy" names GroupMember's field).
    //cascade: saving or deleting the group also saves or deletes its members.
    //orphanRemoval: a member taken out of this set is deleted from the table.
    @OneToMany(mappedBy = "group", cascade = CascadeType.ALL, orphanRemoval = true)
    private Set<GroupMember> members = new HashSet<>();

    //Personal invites to this group. Only here so they are deleted with it; InviteService reads them
    //through GroupInviteRepository, so they are never loaded with the group.
    @OneToMany(mappedBy = "group", cascade = CascadeType.REMOVE)
    private Set<GroupInvite> invites = new HashSet<>();

    @Column(nullable = false, updatable = false)
    private LocalDate createdAt;

    public GroupMember addMember(UUID userId, String displayName, GroupRole role) {
        GroupMember member = new GroupMember(this, userId, displayName, role);
        members.add(member);
        return member;
    }

    public Optional<GroupMember> findMember(UUID userId) {
        return members.stream()
                .filter(member -> member.getUserId().equals(userId))
                .findFirst();
    }

    public boolean isMember(UUID userId) {
        return findMember(userId).isPresent();
    }

    public GroupMember getOwner() {
        return members.stream()
                .filter(member -> member.getRole() == GroupRole.OWNER)
                .findFirst()
                .orElseThrow(() -> new IllegalStateException("Group " + groupId + " has no owner"));
    }

    public Set<UUID> getMemberIds() {
        return members.stream().map(GroupMember::getUserId).collect(Collectors.toSet());
    }
}
