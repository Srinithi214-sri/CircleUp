package com.example.circleup.exception;

import java.util.UUID;

import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

//Thrown when a user tries to join a group they are already in -> 409
public class AlreadyGroupMemberException extends ResponseStatusException {
    public AlreadyGroupMemberException(UUID groupId, UUID userId) {
        super(HttpStatus.CONFLICT, "User " + userId + " is already a member of group " + groupId);
    }
}
