package com.circleup.location_service.service;

import java.util.UUID;

import org.springframework.stereotype.Component;

import com.circleup.location_service.exception.NotGroupMemberException;

/** The one place that decides whether a caller may act in a group: only its members may. */
@Component
public class GroupAuthorization {

    private final GroupMembershipClient groupMembershipClient;

    public GroupAuthorization(GroupMembershipClient groupMembershipClient) {
        this.groupMembershipClient = groupMembershipClient;
    }

    /**
     * @param bearerToken the caller's JWT, forwarded to group-service
     * @throws NotGroupMemberException the caller is not a member (or the group does not exist)
     */
    public void requireMember(UUID groupId, UUID userId, String bearerToken) {
        if (!groupMembershipClient.isMember(groupId, userId, bearerToken)) {
            throw new NotGroupMemberException(groupId);
        }
    }
}
