package com.example.circleup.exception;

import java.util.UUID;

import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

//Thrown when a user who is not in the group is used where a member is required -> 400
public class NotGroupMemberException extends ResponseStatusException {
    public NotGroupMemberException(UUID groupId, UUID userId) {
        super(HttpStatus.BAD_REQUEST, "User " + userId + " is not a member of group " + groupId);
    }
}
