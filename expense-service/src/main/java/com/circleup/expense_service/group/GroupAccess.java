package com.circleup.expense_service.group;

import java.util.UUID;

import org.springframework.stereotype.Component;

import com.circleup.expense_service.exception.GroupNotAccessibleException;
import com.circleup.expense_service.security.Caller;
import com.circleup.expense_service.util.Uuids;

/**
 * Membership questions answered by group-service for the current caller. Never call this inside
 * a database transaction.
 */
@Component
public class GroupAccess {

    private final GroupClient groupClient;

    public GroupAccess(GroupClient groupClient) {
        this.groupClient = groupClient;
    }

    /**
     * The group, provided the caller belongs to it.
     *
     * @throws GroupNotAccessibleException the group does not exist or the caller is not a member
     * @throws IllegalStateException       a legacy (non-UUID) group ID reached this point; callers
     *                                     must filter those out first, they are never sent out
     */
    public GroupView requireMembership(String groupId, Caller caller) {
        UUID id = Uuids.parse(groupId).orElseThrow(() ->
                new IllegalStateException("Legacy group IDs are never sent to group-service"));

        GroupView group = groupClient.getGroup(id, caller.token());

        // group-service only answers members, but do not rely on that alone
        if (!group.isMember(caller.userId())) {
            throw new GroupNotAccessibleException();
        }
        return group;
    }

    /**
     * A group ID from a read request (history, balances, debts), checked the same way as
     * {@link #requireMembership}, in the lower-case form this service stores.
     *
     * @throws IllegalArgumentException    the group ID is blank or not a UUID (legacy group IDs cannot be
     *                                     checked with group-service, so they are never read)
     * @throws GroupNotAccessibleException the group does not exist or the caller is not a member
     */
    public String requireMemberGroupId(String groupId, Caller caller) {
        if (groupId == null || groupId.isBlank()) {
            throw new IllegalArgumentException("Group ID is required");
        }
        if (!Uuids.isUuid(groupId)) {
            throw new IllegalArgumentException("Group ID must be a valid UUID");
        }
        String storedGroupId = Uuids.normalize(groupId);
        requireMembership(storedGroupId, caller);
        return storedGroupId;
    }

    /** True when the user ID is a UUID and that user belongs to the group. */
    public static boolean isMember(GroupView group, String userId) {
        return Uuids.parse(userId).map(group::isMember).orElse(false);
    }
}
