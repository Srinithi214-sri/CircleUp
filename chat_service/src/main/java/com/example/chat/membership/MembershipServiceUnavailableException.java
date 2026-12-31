package com.example.chat.membership;

import org.springframework.http.HttpStatus;

import com.example.chat.exception.ChatException;

public class MembershipServiceUnavailableException extends ChatException {
    public MembershipServiceUnavailableException(Throwable cause) {
        super(HttpStatus.SERVICE_UNAVAILABLE, "MEMBERSHIP_SERVICE_UNAVAILABLE",
                "Group membership could not be verified", cause);
    }
}
