package com.example.circleup.exception;

import java.util.UUID;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.ResponseStatus;

//Thrown when a user tries to join a group they are already in -> Spring sends 409
@ResponseStatus(HttpStatus.CONFLICT)
public class AlreadyGroupMemberException extends RuntimeException {
    public AlreadyGroupMemberException(UUID groupId, UUID userId) {
        super("User " + userId + " is already a member of group " + groupId);
    }
}
