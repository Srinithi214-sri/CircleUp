package com.example.circleup.service;

import java.security.SecureRandom;
import java.time.LocalDate;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.example.circleup.dto.GroupCreateRequest;
import com.example.circleup.dto.GroupSummary;
import com.example.circleup.dto.GroupUpdateRequest;
import com.example.circleup.events.GroupChange;
import com.example.circleup.events.GroupDeletedEvent;
import com.example.circleup.events.GroupRenamedEvent;
import com.example.circleup.events.MemberAddedEvent;
import com.example.circleup.events.MemberRemovedEvent;
import com.example.circleup.events.RoleChangedEvent;
import com.example.circleup.exception.AlreadyGroupMemberException;
import com.example.circleup.exception.GroupFullException;
import com.example.circleup.exception.GroupNotFoundException;
import com.example.circleup.exception.GroupPermissionException;
import com.example.circleup.exception.InvalidRoleChangeException;
import com.example.circleup.exception.InviteNotFoundException;
import com.example.circleup.exception.NotGroupMemberException;
import com.example.circleup.exception.OwnerCannotLeaveException;
import com.example.circleup.model.GroupMember;
import com.example.circleup.model.GroupRole;
import com.example.circleup.model.Groups;
import com.example.circleup.repository.GroupRepository;

//The group service's own rules: who can do what in a group (see GroupRole) and how big a group can get.
//Methods that change data are @Transactional: JPA writes every change to a loaded group or member
//by itself when the method ends, so no save() is needed there.
@Service
public class GroupService {

    //No 0/O or 1/I, so codes are easy to read out and type
    private static final String INVITE_ALPHABET = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789";
    private static final int INVITE_LENGTH = 10;
    private static final SecureRandom RANDOM = new SecureRandom();

    private final GroupRepository groupRepository;
    private final ApplicationEventPublisher events;
    private final int maxMembers;

    public GroupService(GroupRepository groupRepository,
                        ApplicationEventPublisher events,
                        @Value("${circleup.groups.max-members}") int maxMembers) {
        this.groupRepository = groupRepository;
        this.events = events;
        this.maxMembers = maxMembers;
    }

    //Add a new group. The creator is its owner and first member.
    @Transactional
    public Groups addGroup(GroupCreateRequest groupCreateRequest, UUID ownerId, String ownerName) {
        Groups newGroup = new Groups();
        newGroup.setGroupName(groupCreateRequest.getGroupName().trim());
        newGroup.setGroupDescription(blankToNull(groupCreateRequest.getGroupDescription()));
        newGroup.setInviteCode(newInviteCode());
        newGroup.setCreatedAt(LocalDate.now());
        newGroup.addMember(ownerId, ownerName, GroupRole.OWNER);

        //save() also generates the groupId, and saves the owner's membership too (cascade)
        return groupRepository.save(newGroup);
    }

    //One page of the groups userId is a member of
    public Page<GroupSummary> getMyGroups(UUID userId, int page, int size) {
        return groupRepository.findSummariesForMember(userId, PageRequest.of(page, size));
    }

    //Get a group by its id, with no member check. Only for the other services (the gRPC endpoint).
    public Optional<Groups> getGroup(UUID groupId) {
        return groupRepository.findById(groupId);
    }

    //Get a group for one of its members. To anyone else it does not exist (404),
    //so strangers cannot find out who is in it.
    public Groups getGroupForMember(UUID groupId, UUID userId) {
        Groups group = groupRepository.findById(groupId)
                .orElseThrow(() -> new GroupNotFoundException(groupId));
        if (!group.isMember(userId)) {
            throw new GroupNotFoundException(groupId);
        }
        return group;
    }

    //Change the name and/or description (owner and admins). A field that was not sent stays the same.
    @Transactional
    public Groups updateGroup(UUID groupId, UUID requesterId, GroupUpdateRequest request) {
        Groups group = findGroupForRole(groupId, requesterId, GroupRole.ADMIN, "edit the group");
        if (request.getGroupName() != null) {
            String oldName = group.getGroupName();
            group.setGroupName(request.getGroupName().trim());
            if (!oldName.equals(group.getGroupName())) {
                events.publishEvent(new GroupRenamedEvent(changeBy(group, requesterId), oldName));
            }
        }
        if (request.getGroupDescription() != null) {
            group.setGroupDescription(blankToNull(request.getGroupDescription()));
        }
        return group;
    }

    //Delete a group (owner only). Its memberships are deleted with it (cascade).
    @Transactional
    public void deleteGroup(UUID groupId, UUID requesterId) {
        Groups group = findGroupForRole(groupId, requesterId, GroupRole.OWNER, "delete the group");
        GroupChange change = changeBy(group, requesterId);
        groupRepository.delete(group);

        //Passed on to the other services once the delete is committed (see GroupEventPublisher)
        events.publishEvent(new GroupDeletedEvent(change));
    }

    //Hand the group over (owner only). The new owner must already be a member.
    //The old owner stays in the group as a normal member.
    @Transactional
    public Groups changeOwner(UUID groupId, UUID requesterId, UUID newOwnerId) {
        Groups group = findGroupForRole(groupId, requesterId, GroupRole.OWNER, "hand the group over");
        GroupMember newOwner = group.findMember(newOwnerId)
                .orElseThrow(() -> new NotGroupMemberException(groupId, newOwnerId));

        boolean alreadyOwner = newOwner.getRole() == GroupRole.OWNER;
        group.getOwner().setRole(GroupRole.MEMBER);
        newOwner.setRole(GroupRole.OWNER);
        if (!alreadyOwner) {
            events.publishEvent(new RoleChangedEvent(
                    changeBy(group, requesterId), newOwnerId, newOwner.getDisplayName(), GroupRole.OWNER));
        }
        return group;
    }

    //Make a member an admin, or an admin a normal member again (owner only)
    @Transactional
    public Groups changeRole(UUID groupId, UUID requesterId, UUID memberId, GroupRole role) {
        Groups group = findGroupForRole(groupId, requesterId, GroupRole.OWNER, "change roles");
        if (role == GroupRole.OWNER) {
            throw new InvalidRoleChangeException("To make someone the owner, hand the group over instead");
        }

        GroupMember member = group.findMember(memberId)
                .orElseThrow(() -> new NotGroupMemberException(groupId, memberId));
        if (member.getRole() == GroupRole.OWNER) {
            throw new InvalidRoleChangeException("The owner's role cannot be changed: hand the group over first");
        }

        if (member.getRole() != role) {
            member.setRole(role);
            events.publishEvent(new RoleChangedEvent(
                    changeBy(group, requesterId), memberId, member.getDisplayName(), role));
        }
        return group;
    }

    //Join a group with its invite code
    @Transactional
    public Groups joinGroup(String inviteCode, UUID userId, String name) {
        //Locks the group until the transaction ends, so the checks below cannot race with another join
        Groups group = groupRepository.findByInviteCode(inviteCode.trim().toUpperCase(Locale.ROOT))
                .orElseThrow(InviteNotFoundException::new);

        if (group.isMember(userId)) {
            throw new AlreadyGroupMemberException(group.getGroupId(), userId);
        }
        if (group.getMembers().size() >= maxMembers) {
            throw new GroupFullException(group.getGroupId(), maxMembers);
        }

        GroupMember joined = group.addMember(userId, name, GroupRole.MEMBER);
        events.publishEvent(new MemberAddedEvent(GroupChange.of(group, joined)));
        return group;
    }

    //The code people need to join (owner and admins)
    public String getInviteCode(UUID groupId, UUID requesterId) {
        return findGroupForRole(groupId, requesterId, GroupRole.ADMIN, "see the invite code").getInviteCode();
    }

    //A new invite code; the old one stops working (owner and admins).
    //Useful when the code was shared with the wrong people.
    @Transactional
    public String renewInviteCode(UUID groupId, UUID requesterId) {
        Groups group = findGroupForRole(groupId, requesterId, GroupRole.ADMIN, "renew the invite code");
        group.setInviteCode(newInviteCode());
        return group.getInviteCode();
    }

    //Remove memberId from a group. Anyone can remove themselves (leave). The owner can remove anyone else;
    //admins can remove normal members but not other admins. The owner cannot leave: they must hand
    //the group over first, or delete it.
    @Transactional
    public void removeMember(UUID groupId, UUID requesterId, UUID memberId) {
        Groups group = getGroupForMember(groupId, requesterId);
        GroupMember requester = group.findMember(requesterId).orElseThrow();
        GroupRole requesterRole = requester.getRole();
        GroupMember member = group.findMember(memberId)
                .orElseThrow(() -> new NotGroupMemberException(groupId, memberId));

        if (member.getRole() == GroupRole.OWNER) {
            throw new OwnerCannotLeaveException(groupId);
        }

        boolean leaving = requesterId.equals(memberId);
        boolean allowed = leaving
                || requesterRole == GroupRole.OWNER
                || (requesterRole == GroupRole.ADMIN && member.getRole() == GroupRole.MEMBER);
        if (!allowed) {
            throw new GroupPermissionException(groupId, "remove this member");
        }

        //orphanRemoval on Groups.members: the row is deleted from group_memberships when the transaction ends
        group.getMembers().remove(member);

        //Passed on to the other services once the removal is committed (see GroupEventPublisher)
        events.publishEvent(new MemberRemovedEvent(
                GroupChange.of(group, requester), memberId, member.getDisplayName()));
    }

    private static GroupChange changeBy(Groups group, UUID requesterId) {
        return GroupChange.of(group, group.findMember(requesterId).orElseThrow());
    }

    //Finds the group and checks that requesterId has at least the given role in it.
    //Non-members get 404 as everywhere else; members without the role get 403.
    //Package-private: InviteService uses the same check.
    Groups findGroupForRole(UUID groupId, UUID requesterId, GroupRole needed, String action) {
        Groups group = getGroupForMember(groupId, requesterId);
        GroupRole role = group.findMember(requesterId).orElseThrow().getRole();
        if (!role.isAtLeast(needed)) {
            throw new GroupPermissionException(groupId, action);
        }
        return group;
    }

    //A random code no other group has. SecureRandom, so codes cannot be guessed from earlier ones.
    private String newInviteCode() {
        String code;
        do {
            StringBuilder builder = new StringBuilder(INVITE_LENGTH);
            for (int i = 0; i < INVITE_LENGTH; i++) {
                builder.append(INVITE_ALPHABET.charAt(RANDOM.nextInt(INVITE_ALPHABET.length())));
            }
            code = builder.toString();
        } while (groupRepository.existsByInviteCode(code));
        return code;
    }

    private static String blankToNull(String text) {
        return text == null || text.isBlank() ? null : text.trim();
    }
}
