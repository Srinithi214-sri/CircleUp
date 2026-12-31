package com.example.circleup.dto;

import java.time.Instant;
import java.util.UUID;

import com.example.circleup.model.GroupRole;

//One line in the list of "my groups": enough to show the list, without every member.
//GroupRepository fills it straight from the database.
//joinedAt is when you joined (for the creator: when it was made), so the app can put new groups at the top.
public record GroupSummary(
        UUID groupId,
        String groupName,
        String groupDescription,
        GroupRole myRole,
        int memberCount,
        Instant joinedAt) {
}
