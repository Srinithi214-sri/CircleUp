package com.example.chat.membership;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

import com.example.chat.cache.ChatCacheService;
import com.example.chat.exception.ChatException;
import com.example.chat.security.AuthenticatedUser;

@Service
public class GroupAccessService {
    private static final Logger log = LoggerFactory.getLogger(GroupAccessService.class);

    private final GroupMembershipClient membershipClient;
    private final ChatCacheService cache;

    public GroupAccessService(GroupMembershipClient membershipClient) {
        this(membershipClient, null);
    }

    @Autowired
    public GroupAccessService(GroupMembershipClient membershipClient,
                              @Autowired(required = false) ChatCacheService cache) {
        this.membershipClient = membershipClient;
        this.cache = cache;
    }

    public void requireMember(UUID groupId, AuthenticatedUser user) {
        boolean member = isMember(groupId, user);
        if (!member) {
            throw new ChatException(HttpStatus.FORBIDDEN, "NOT_GROUP_MEMBER",
                    "You are not authorized to access this group");
        }
        String displayName = user.resolvedDisplayName();
        if (cache != null && displayName != null) {
            cache.putUsername(user.userId(), displayName);
        }
    }

    public boolean isMember(UUID groupId, AuthenticatedUser user) {
        if (cache != null) {
            Optional<Boolean> cached = cache.getMembership(groupId, user.userId());
            if (cached.isPresent()) {
                return cached.get();
            }
        }
        boolean member = membershipClient.isMember(groupId, user.userId(), user.accessToken());
        if (cache != null) {
            cache.putMembership(groupId, user.userId(), member);
        }
        return member;
    }

    public String resolveUsername(UUID groupId, UUID userId, String preferredName, String accessToken) {
        if (preferredName != null && !preferredName.isBlank()) {
            String trimmed = preferredName.trim();
            if (cache != null) {
                cache.putUsername(userId, trimmed);
            }
            return trimmed;
        }
        if (cache != null) {
            Optional<String> cached = cache.getUsername(userId);
            if (cached.isPresent()) {
                return cached.get();
            }
        }
        Map<String, String> members = loadMemberNames(groupId, accessToken);
        String fromGroup = members.get(userId.toString());
        if (fromGroup != null && !fromGroup.isBlank()) {
            return fromGroup;
        }
        return userId.toString().substring(0, 8);
    }

    public Map<String, String> loadMemberNames(UUID groupId, String accessToken) {
        if (cache != null) {
            Optional<Map<String, String>> cached = cache.getGroupMembers(groupId);
            if (cached.isPresent()) {
                return cached.get();
            }
        }
        try {
            List<GroupMemberProfile> profiles = membershipClient.getMembers(groupId, accessToken);
            Map<String, String> names = new LinkedHashMap<>();
            for (GroupMemberProfile profile : profiles) {
                String name = (profile.displayName() != null && !profile.displayName().isBlank())
                        ? profile.displayName().trim()
                        : profile.userId().toString().substring(0, 8);
                names.put(profile.userId().toString(), name);
                if (cache != null && profile.displayName() != null && !profile.displayName().isBlank()) {
                    cache.putUsername(profile.userId(), profile.displayName().trim());
                }
            }
            if (cache != null && !names.isEmpty()) {
                cache.putGroupMembers(groupId, names);
            }
            return names;
        } catch (RuntimeException exception) {
            log.warn("Could not load member names for group {}: {}", groupId, exception.getMessage());
            return Map.of();
        }
    }
}
