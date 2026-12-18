package com.example.circleup.exception;

import java.util.UUID;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.ResponseStatus;

//Thrown when a user who is not in the group is used where a member is required -> Spring sends 400
@ResponseStatus(HttpStatus.BAD_REQUEST)
public class NotGroupMemberException extends RuntimeException {
    public NotGroupMemberException(UUID groupId, UUID userId) {
        super("User " + userId + " is not a member of group " + groupId);
    }
}
