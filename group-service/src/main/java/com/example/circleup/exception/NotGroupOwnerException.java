package com.example.circleup.exception;

import java.util.UUID;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.ResponseStatus;

//Thrown when someone who is not the owner tries an owner-only action -> Spring sends 403
@ResponseStatus(HttpStatus.FORBIDDEN)
public class NotGroupOwnerException extends RuntimeException {
    public NotGroupOwnerException(UUID groupId, UUID requesterId) {
        super("User " + requesterId + " is not the owner of group " + groupId);
    }
}
