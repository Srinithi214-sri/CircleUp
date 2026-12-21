package com.example.circleup.exception;

import java.util.UUID;

import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

//Thrown when no group exists with the given id, or the user is not in it -> 404
public class GroupNotFoundException extends ResponseStatusException {
    public GroupNotFoundException(UUID groupId) {
        super(HttpStatus.NOT_FOUND, "Group not found: " + groupId);
    }
}
