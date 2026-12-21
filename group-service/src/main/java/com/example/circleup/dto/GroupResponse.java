package com.example.circleup.dto;

import java.time.Instant;
import java.time.LocalDate;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;

import com.example.circleup.model.GroupMember;
import com.example.circleup.model.GroupRole;
import com.example.circleup.model.Groups;

//What the API sends back for one group. The controller never returns the Groups entity itself,
//so a column added to the table (like inviteCode) only appears in the API once it is added here too.
public record GroupResponse(
        UUID groupId,
        String groupName,
        String groupDescription,
        UUID groupOwnerId,
        int memberCount,
        List<Member> members,
        LocalDate createdAt) {

    public record Member(UUID userId, String name, GroupRole role, Instant joinedAt) {
    }

    public static GroupResponse from(Groups group) {
        List<Member> members = group.getMembers().stream()
                //The owner first, then admins, then everyone else in the order they joined
                .sorted(Comparator.comparing(GroupMember::getRole).reversed()
                        .thenComparing(GroupMember::getJoinedAt))
                .map(member -> new Member(
                        member.getUserId(), member.getDisplayName(), member.getRole(), member.getJoinedAt()))
                .toList();

        return new GroupResponse(
                group.getGroupId(),
                group.getGroupName(),
                group.getGroupDescription(),
                group.getOwner().getUserId(),
                members.size(),
                members,
                group.getCreatedAt());
    }
}
