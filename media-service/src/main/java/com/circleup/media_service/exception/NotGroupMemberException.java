package com.circleup.media_service.exception;

import java.util.UUID;

// The caller is not a member of the group they tried to upload to. Maps to 403.
// group-service answers "not a member" for a group that does not exist, so this covers that case too.
public class NotGroupMemberException extends RuntimeException {

    public NotGroupMemberException(UUID groupId) {
        super("You are not a member of group " + groupId);
    }
}
