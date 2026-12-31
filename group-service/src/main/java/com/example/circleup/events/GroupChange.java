package com.example.circleup.events;

import java.util.Set;
import java.util.UUID;

import com.example.circleup.model.GroupMember;
import com.example.circleup.model.Groups;

//What every event says: which group, who did it, and who is in the group after the change
//(for a deleted group: who was in it). With the members here, nobody has to ask group-service for them.
public record GroupChange(UUID groupId, String groupName, UUID actorId, String actorName, Set<UUID> memberIds) {

    public static GroupChange of(Groups group, GroupMember actor) {
        return new GroupChange(group.getGroupId(), group.getGroupName(), actor.getUserId(), actor.getDisplayName(),
                group.getMemberIds());
    }
}
