package com.example.circleup.service;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.example.circleup.dto.GroupCreateRequest;
import com.example.circleup.exception.AlreadyGroupMemberException;
import com.example.circleup.exception.GroupNotFoundException;
import com.example.circleup.exception.NotGroupMemberException;
import com.example.circleup.exception.NotGroupOwnerException;
import com.example.circleup.model.Groups;
import com.example.circleup.repository.GroupRepository;

@Service
public class GroupService {
    private final GroupRepository groupRepository;

    public GroupService(GroupRepository groupRepository) {
        this.groupRepository = groupRepository;
    }

    //Add a new group. The owner is also its first member.
    public Groups addGroup(GroupCreateRequest groupCreateRequest, UUID ownerId) {
        Groups newGroup = new Groups();
        newGroup.setGroupName(groupCreateRequest.getGroupName());
        newGroup.setGroupDescription(groupCreateRequest.getGroupDescription());
        newGroup.setGroupOwnerId(ownerId);
        newGroup.getGroupMembers().add(ownerId);
        newGroup.setCreatedAt(LocalDate.now());

        //save() also generates the groupId
        return groupRepository.save(newGroup);
    }

    //Get all groups
    public List<Groups> getAllGroups() {
        return groupRepository.findAll();
    }

    //Get a group by its id
    public Optional<Groups> getGroup(UUID groupId) {
        return groupRepository.findById(groupId);
    }

    //Delete a group by its id (only the owner can do this)
    @Transactional
    public void deleteGroup(UUID groupId, UUID requesterId) {
        Groups group = findGroupOwnedBy(groupId, requesterId);
        groupRepository.delete(group);
    }

    //Change the owner of a group (only the current owner can do this)
    //The new owner must already be a member. The old owner stays in the group as a normal member.
    @Transactional
    public Groups changeOwner(UUID groupId, UUID requesterId, UUID newOwnerId) {
        Groups group = findGroupOwnedBy(groupId, requesterId);

        if (!group.getGroupMembers().contains(newOwnerId)) {
            throw new NotGroupMemberException(groupId, newOwnerId);
        }

        //No save() needed: inside @Transactional, JPA writes changes to a loaded entity by itself
        group.setGroupOwnerId(newOwnerId);
        return group;
    }

    //Join a group: adds userId to the group's members
    @Transactional
    public Groups joinGroup(UUID groupId, UUID userId) {
        Groups group = findGroup(groupId);

        //add() returns false if the id was already in the set
        if (!group.getGroupMembers().add(userId)) {
            throw new AlreadyGroupMemberException(groupId, userId);
        }

        //If the same user joins twice at the same moment, both pass the check above
        //and the database's primary key stops the second one
        try {
            groupRepository.flush();
        } catch (DataIntegrityViolationException e) {
            throw new AlreadyGroupMemberException(groupId, userId);
        }

        return group;
    }

    //Finds the group, or throws GroupNotFoundException (404).
    private Groups findGroup(UUID groupId) {
        return groupRepository.findById(groupId)
                .orElseThrow(() -> new GroupNotFoundException(groupId));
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
