package com.circleup.location_service.exception;

import java.util.UUID;

// The caller is not a member of the group. group-service also answers "not a member" for a group
// that does not exist, so this covers that case too. Maps to 403.
public class NotGroupMemberException extends RuntimeException {

    public NotGroupMemberException(UUID groupId) {
        super("You are not a member of group " + groupId);
    }
}
