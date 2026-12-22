package com.example.exception;

public class GroupMembershipVerificationUnavailableException extends RuntimeException {
    public GroupMembershipVerificationUnavailableException() {
        super("Group membership verification is not configured");
    }
}
