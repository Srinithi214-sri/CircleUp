package com.example.circleup.exception;

import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

//Thrown when a role change is not possible, e.g. making someone OWNER this way -> 400
public class InvalidRoleChangeException extends ResponseStatusException {
    public InvalidRoleChangeException(String reason) {
        super(HttpStatus.BAD_REQUEST, reason);
    }
}
