package com.example.circleup.exception;

import java.util.UUID;

import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

//Thrown when someone tries to join a group that has reached circleup.groups.max-members -> 409
public class GroupFullException extends ResponseStatusException {
    public GroupFullException(UUID groupId, int maxMembers) {
        super(HttpStatus.CONFLICT, "Group " + groupId + " is full (" + maxMembers + " members)");
    }
}
