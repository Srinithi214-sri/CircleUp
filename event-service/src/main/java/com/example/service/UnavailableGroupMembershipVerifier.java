package com.example.service;

import com.example.exception.GroupMembershipVerificationUnavailableException;
import java.util.UUID;

/** Fails closed until a real membership adapter is configured. */
public class UnavailableGroupMembershipVerifier implements GroupMembershipVerifier {
    @Override
    public boolean isMember(UUID groupId, UUID userId) {
        throw new GroupMembershipVerificationUnavailableException();
    }
}
