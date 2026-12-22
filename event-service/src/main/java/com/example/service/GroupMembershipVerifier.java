package com.example.service;

import java.util.UUID;

/** Integration seam for a future Group Service adapter. */
public interface GroupMembershipVerifier {
    boolean isMember(UUID groupId, UUID userId);
}
