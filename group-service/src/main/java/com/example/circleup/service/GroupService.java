package com.example.circleup.service;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

import org.springframework.stereotype.Service;

import com.example.circleup.dto.GroupCreateRequest;
import com.example.circleup.exception.AlreadyGroupMemberException;
import com.example.circleup.exception.GroupNotFoundException;
import com.example.circleup.exception.NotGroupMemberException;
import com.example.circleup.exception.NotGroupOwnerException;
import com.example.circleup.model.Groups;

@Service
public class GroupService {
    private final Map<UUID, Groups> groups = new ConcurrentHashMap<>();


    //Add a new group
    public Groups addGroup(GroupCreateRequest groupCreateRequest) {
        UUID groupId = UUID.randomUUID();

        Groups newGroup = new Groups();
        newGroup.setGroupId(groupId);
        newGroup.setGroupName(groupCreateRequest.getGroupName());
        newGroup.setGroupDescription(groupCreateRequest.getGroupDescription());
        newGroup.setGroupOwnerId(groupCreateRequest.getGroupOwnerId());

        //A thread-safe set, because several users can join the same group at the same time
        Set<UUID> members = ConcurrentHashMap.newKeySet();
        members.add(groupCreateRequest.getGroupOwnerId());
        newGroup.setGroupMembers(members);

        newGroup.setCreatedAt(LocalDate.now());

        groups.put(groupId, newGroup);
        return newGroup;
    }

    //Get all groups
    public List<Groups> getAllGroups() {
        return new ArrayList<>(groups.values());
    }

    //Get a group by its id
    public Optional<Groups> getGroup(UUID groupId) {
        return Optional.ofNullable(groups.get(groupId));
    }

    //Delete a group by its id (only the owner can do this)
    public void deleteGroup(UUID groupId, UUID requesterId) {
        findGroupOwnedBy(groupId, requesterId);
        groups.remove(groupId);
    }

    //Change the owner of a group (only the current owner can do this)
    //The new owner must already be a member. The old owner stays in the group as a normal member.
    public Groups changeOwner(UUID groupId, UUID requesterId, UUID newOwnerId) {
        Groups group = findGroupOwnedBy(groupId, requesterId);

        if (!group.getGroupMembers().contains(newOwnerId)) {
            throw new NotGroupMemberException(groupId, newOwnerId);
        }

        group.setGroupOwnerId(newOwnerId);
        return group;
    }

    //Join a group: adds userId to the group's members
    public Groups joinGroup(UUID groupId, UUID userId) {
        Groups group = findGroup(groupId);

        //add() returns false if the id was already in the set
        if (!group.getGroupMembers().add(userId)) {
            throw new AlreadyGroupMemberException(groupId, userId);
        }

        return group;
    }

    //Finds the group, or throws GroupNotFoundException (404).
    private Groups findGroup(UUID groupId) {
        Groups group = groups.get(groupId);
        if (group == null) {
            throw new GroupNotFoundException(groupId);
        }
        return group;
    }

    //Finds the group and checks that requesterId is its owner.
    private Groups findGroupOwnedBy(UUID groupId, UUID requesterId) {
        Groups group = findGroup(groupId);
        if (!group.getGroupOwnerId().equals(requesterId)) {
            throw new NotGroupOwnerException(groupId, requesterId);
        }
        return group;
    }
}
