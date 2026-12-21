package com.example.circleup.dto;

import java.util.UUID;

import com.example.circleup.model.GroupRole;

//One line in the list of "my groups": enough to show the list, without every member.
//GroupRepository fills it straight from the database.
public record GroupSummary(
        UUID groupId,
        String groupName,
        String groupDescription,
        GroupRole myRole,
        int memberCount) {
}
