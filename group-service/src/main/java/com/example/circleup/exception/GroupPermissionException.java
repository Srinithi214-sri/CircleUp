package com.example.circleup.exception;

import java.util.UUID;

import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

//Thrown when a member's role does not allow what they tried, e.g. an admin deleting the group -> 403
public class GroupPermissionException extends ResponseStatusException {
    public GroupPermissionException(UUID groupId, String action) {
        super(HttpStatus.FORBIDDEN, "Your role in group " + groupId + " does not allow you to " + action);
    }
}
