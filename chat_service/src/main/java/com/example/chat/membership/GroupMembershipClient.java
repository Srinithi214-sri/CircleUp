package com.example.chat.membership;

import java.util.List;
import java.util.UUID;

public interface GroupMembershipClient {
    boolean isMember(UUID groupId, UUID userId, String accessToken);

    default List<GroupMemberProfile> getMembers(UUID groupId, String accessToken) {
        return List.of();
    }
}
