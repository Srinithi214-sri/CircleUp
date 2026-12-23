package com.example.exception;

import java.util.UUID;

public class UserNotGroupMemberException extends RuntimeException {
    public UserNotGroupMemberException(UUID groupId) {
        super("You must be a member of group " + groupId + " to create an event");
    }
}
