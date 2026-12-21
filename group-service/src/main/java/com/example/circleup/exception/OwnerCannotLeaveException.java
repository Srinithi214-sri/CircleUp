package com.example.circleup.exception;

import java.util.UUID;

import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

//Thrown when the owner tries to leave (or be removed from) their own group -> 409
//A group always needs an owner, so they must hand it over first, or delete the group
public class OwnerCannotLeaveException extends ResponseStatusException {
    public OwnerCannotLeaveException(UUID groupId) {
        super(HttpStatus.CONFLICT,
                "The owner cannot leave group " + groupId + ": transfer ownership first or delete the group");
    }
}
