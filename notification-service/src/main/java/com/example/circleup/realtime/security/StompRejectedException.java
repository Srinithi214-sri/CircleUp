package com.example.circleup.realtime.security;

import org.springframework.http.HttpStatus;

//A frame from the browser that we refuse: no token, not a member, a destination it may not use...
//The message is shown to the browser as it is, so it must make sense to a person and never hold internals.
//The status is the HTTP status that means the same thing, for the RFC 9457 body (see ProblemMessage).
public class StompRejectedException extends RuntimeException {

    private final HttpStatus status;

    public StompRejectedException(HttpStatus status, String message) {
        super(message);
        this.status = status;
    }

    public HttpStatus getStatus() {
        return status;
    }
}
