package com.example.circleup.exception;

import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

//Thrown when no group has the invite code someone tried to join with (wrong, or renewed since) -> 404
public class InviteNotFoundException extends ResponseStatusException {
    public InviteNotFoundException() {
        super(HttpStatus.NOT_FOUND, "No group has this invite code");
    }
}
