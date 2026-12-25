package com.circleup.media_service.exception;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.ResponseStatus;

// group-service could not give a usable answer: unreachable, too slow, token rejected or bad reply
@ResponseStatus(HttpStatus.SERVICE_UNAVAILABLE)
public class GroupServiceUnavailableException extends RuntimeException {

    public GroupServiceUnavailableException(String message, Throwable cause) {
        super("Group Service unavailable: " + message, cause);
    }
}
