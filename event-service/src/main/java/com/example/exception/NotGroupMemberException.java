package com.example.exception;

import java.util.UUID;

// The current user is not a member of the group the event belongs to -> 403
public class NotGroupMemberException extends RuntimeException {
    public NotGroupMemberException(UUID groupId) {
        super("You are not a member of group " + groupId);
    }
}
