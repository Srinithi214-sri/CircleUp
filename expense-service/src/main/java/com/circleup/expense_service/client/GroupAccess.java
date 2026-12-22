package com.circleup.expense_service.client;

import java.util.Collection;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;

import org.springframework.stereotype.Component;

import com.circleup.expense_service.exception.GroupServiceUnavailableException;
import com.circleup.expense_service.exception.NotGroupMemberException;
import com.circleup.expense_service.security.AuthenticatedUser;
import com.example.circleup.grpc.GetMembersRequest;
import com.example.circleup.grpc.GroupMembershipGrpc;

import io.grpc.Status;
import io.grpc.StatusRuntimeException;

// Asks group-service, over gRPC, who is in a group, and refuses requests that involve anyone else
@Component
public class GroupAccess {

    private final GroupMembershipGrpc.GroupMembershipBlockingStub groups;

    public GroupAccess(GroupMembershipGrpc.GroupMembershipBlockingStub groups) {
        this.groups = groups;
    }

    // Throws NotGroupMemberException (403) unless the current user is in the group
    public void requireMember(String groupId) {
        requireMembers(groupId, Set.of());
    }

    // Also checks the other people the request is about, for example who paid and who shares the cost:
    // each of them must be in the group too, or the request is invalid (400).
    // Blank ids are skipped here: ExpenseService and SettlementService reject those with a clearer message.
    public void requireMembers(String groupId, Collection<String> participants) {
        Set<UUID> members = getMembers(groupId);
        if (!members.contains(AuthenticatedUser.currentUserId())) {
            throw new NotGroupMemberException(groupId);
        }
        for (String participant : participants) {
            if (participant != null && !participant.isBlank() && !members.contains(toUuidOrNull(participant))) {
                throw new IllegalArgumentException(participant + " is not a member of group " + groupId);
            }
        }
    }

    private Set<UUID> getMembers(String groupId) {
        UUID id = toUuidOrNull(groupId);
        if (id == null) {
            throw new IllegalArgumentException("groupId must be a group's id (a lowercase UUID)");
        }
        GetMembersRequest request = GetMembersRequest.newBuilder().setGroupId(id.toString()).build();
        try {
            // Gives up after 2 seconds, so a slow group-service cannot block us
            return groups.withDeadlineAfter(2, TimeUnit.SECONDS)
                    .getMembers(request)
                    .getUserIdsList().stream()
                    .map(UUID::fromString)
                    .collect(Collectors.toSet());
        } catch (StatusRuntimeException e) {
            // A group that does not exist has no members, so it gives 403 like any other group you are not in
            if (e.getStatus().getCode() == Status.Code.NOT_FOUND) {
                throw new NotGroupMemberException(groupId);
            }
            // Without an answer we cannot know, so we refuse rather than let anyone in (503)
            throw new GroupServiceUnavailableException(e);
        }
    }

    // Ids are UUIDs in the lowercase form group-service uses; anything else cannot be a member.
    // Requiring that one form means the same group or user is always stored as the same text,
    // so balances add up per person and GroupEventListener finds every row of a deleted group.
    private static UUID toUuidOrNull(String value) {
        try {
            UUID id = UUID.fromString(value);
            return id.toString().equals(value) ? id : null;
        } catch (IllegalArgumentException e) {
            return null;
        }
    }
}
