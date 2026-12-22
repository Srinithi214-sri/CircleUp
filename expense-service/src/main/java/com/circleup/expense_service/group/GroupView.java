package com.circleup.expense_service.group;

import java.util.Collection;
import java.util.List;
import java.util.UUID;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

/**
 * The parts of group-service's GET /groups/{id} response that this service relies on.
 * Every other field (name, description, joinedAt, ...) is ignored, so additions on the
 * group-service side cannot break us.
 *
 * <p>The owner is identified by {@code groupOwnerId}. ADMIN members get no extra rights here.
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record GroupView(UUID groupId, UUID groupOwnerId, List<Member> members) {

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Member(UUID userId, String role) {
    }

    public boolean isMember(UUID userId) {
        return userId != null
                && members.stream().anyMatch(member -> userId.equals(member.userId()));
    }

    public boolean areAllMembers(Collection<UUID> userIds) {
        return userIds.stream().allMatch(this::isMember);
    }

    public boolean isOwner(UUID userId) {
        return userId != null && userId.equals(groupOwnerId);
    }

    /** True when every field this service relies on is present. */
    boolean isComplete() {
        return groupId != null
                && groupOwnerId != null
                && members != null
                && members.stream().allMatch(member -> member != null && member.userId() != null);
    }
}
