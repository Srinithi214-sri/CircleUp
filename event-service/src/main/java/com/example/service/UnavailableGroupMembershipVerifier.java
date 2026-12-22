package com.example.service;

import com.example.exception.GroupMembershipVerificationUnavailableException;
import java.util.UUID;
import org.springframework.stereotype.Component;

/** Fails closed until a real membership adapter is configured. */
@Component
public class UnavailableGroupMembershipVerifier implements GroupMembershipVerifier {
    @Override
    public boolean isMember(UUID groupId, UUID userId) {
        throw new GroupMembershipVerificationUnavailableException();
    }
}
