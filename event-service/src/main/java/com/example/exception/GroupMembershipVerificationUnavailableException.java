package com.example.exception;

public class GroupMembershipVerificationUnavailableException extends RuntimeException {
    public GroupMembershipVerificationUnavailableException() {
        super("Group membership verification is not configured");
    }

    public GroupMembershipVerificationUnavailableException(Throwable cause) {
        super("Group membership verification service is unavailable", cause);
    }
}
