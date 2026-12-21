package com.example.circleup.exception;

import java.util.UUID;

import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

//Thrown when the user has no notification with the given id -> 404
public class NotificationNotFoundException extends ResponseStatusException {
    public NotificationNotFoundException(UUID id) {
        super(HttpStatus.NOT_FOUND, "Notification not found: " + id);
    }
}
