package com.example.chat.websocket;

import java.io.IOException;
import java.util.HashSet;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.WebSocketSession;

/**
 * Tracks active WebSocket sessions and their subscribed groups so removed members
 * lose live access immediately when MEMBER_REMOVED or GROUP_DELETED arrives.
 */
@Component
public class WebSocketSessionRegistry {
    private static final Logger log = LoggerFactory.getLogger(WebSocketSessionRegistry.class);
    private static final CloseStatus ACCESS_REVOKED =
            new CloseStatus(CloseStatus.POLICY_VIOLATION.getCode(), "Group access revoked");
    /** The same code notification-service uses: the browser reconnects with a new token. */
    static final CloseStatus TOKEN_EXPIRED = new CloseStatus(4001, "Your login has expired");

    private final ConcurrentHashMap<String, WebSocketSession> sessionsById = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, UUID> userBySessionId = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, Set<UUID>> groupsBySessionId = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, ConcurrentHashMap<String, UUID>> subscriptionsBySessionId =
            new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, Set<String>> sessionsByGroupUser = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<UUID, Set<String>> sessionsByGroup = new ConcurrentHashMap<>();

    /** Connected, but the tab is in the background. Anything not in here counts as on screen. */
    private final Set<String> hiddenSessionIds = ConcurrentHashMap.newKeySet();

    public void registerSession(WebSocketSession session) {
        if (session != null && session.getId() != null) {
            sessionsById.put(session.getId(), session);
        }
    }

    public void registerSubscription(String sessionId, UUID groupId, UUID userId) {
        registerSubscription(sessionId, null, groupId, userId);
    }

    public void registerSubscription(String sessionId, String subscriptionId, UUID groupId, UUID userId) {
        if (sessionId == null || groupId == null || userId == null) {
            return;
        }
        userBySessionId.put(sessionId, userId);
        groupsBySessionId.computeIfAbsent(sessionId, ignored -> ConcurrentHashMap.newKeySet()).add(groupId);
        if (subscriptionId != null && !subscriptionId.isBlank()) {
            subscriptionsBySessionId
                    .computeIfAbsent(sessionId, ignored -> new ConcurrentHashMap<>())
                    .put(subscriptionId, groupId);
        }
        sessionsByGroupUser.computeIfAbsent(groupUserKey(groupId, userId), ignored -> ConcurrentHashMap.newKeySet())
                .add(sessionId);
        sessionsByGroup.computeIfAbsent(groupId, ignored -> ConcurrentHashMap.newKeySet()).add(sessionId);
    }

    /**
     * Removes one STOMP subscription from active presence tracking. Returns the unsubscribed groupId
     * if this was the session's last subscription to that group, otherwise null.
     */
    public UUID unregisterSubscription(String sessionId, String subscriptionId) {
        if (sessionId == null || subscriptionId == null) {
            return null;
        }
        ConcurrentHashMap<String, UUID> subs = subscriptionsBySessionId.get(sessionId);
        if (subs == null) {
            return null;
        }
        UUID groupId = subs.remove(subscriptionId);
        if (subs.isEmpty()) {
            subscriptionsBySessionId.remove(sessionId, subs);
        }
        if (groupId == null) {
            return null;
        }
        // Keep presence active if the same session still holds another subscription to this group.
        if (subs.containsValue(groupId)) {
            return null;
        }
        Set<UUID> groups = groupsBySessionId.get(sessionId);
        if (groups != null) {
            groups.remove(groupId);
            if (groups.isEmpty()) {
                groupsBySessionId.remove(sessionId, groups);
            }
        }
        UUID userId = userBySessionId.get(sessionId);
        if (userId != null) {
            String key = groupUserKey(groupId, userId);
            Set<String> userSessions = sessionsByGroupUser.get(key);
            if (userSessions != null) {
                userSessions.remove(sessionId);
                if (userSessions.isEmpty()) {
                    sessionsByGroupUser.remove(key, userSessions);
                }
            }
        }
        Set<String> groupSessions = sessionsByGroup.get(groupId);
        if (groupSessions != null) {
            groupSessions.remove(sessionId);
            if (groupSessions.isEmpty()) {
                sessionsByGroup.remove(groupId, groupSessions);
            }
        }
        return groupId;
    }

    /** Whether the session's tab is on screen. Ignored for a session that is already gone. */
    public void setVisible(String sessionId, boolean visible) {
        if (visible) {
            hiddenSessionIds.remove(sessionId);
        } else if (sessionsById.containsKey(sessionId)) {
            hiddenSessionIds.add(sessionId);
        }
    }

    /** Returns the userIds with /topic/groups/{groupId} open in at least one tab that is on screen. */
    public Set<UUID> activeUserIdsInGroup(UUID groupId) {
        if (groupId == null) {
            return Set.of();
        }
        Set<String> sessionIds = sessionsByGroup.get(groupId);
        if (sessionIds == null || sessionIds.isEmpty()) {
            return Set.of();
        }
        Set<UUID> users = new HashSet<>();
        for (String sessionId : Set.copyOf(sessionIds)) {
            UUID userId = userBySessionId.get(sessionId);
            if (userId != null && !hiddenSessionIds.contains(sessionId)) {
                users.add(userId);
            }
        }
        return Set.copyOf(users);
    }

    public void removeSession(String sessionId) {
        if (sessionId == null) {
            return;
        }
        sessionsById.remove(sessionId);
        hiddenSessionIds.remove(sessionId);
        subscriptionsBySessionId.remove(sessionId);
        UUID userId = userBySessionId.remove(sessionId);
        Set<UUID> groups = groupsBySessionId.remove(sessionId);
        if (groups != null) {
            for (UUID groupId : groups) {
                if (userId != null) {
                    String key = groupUserKey(groupId, userId);
                    Set<String> userSessions = sessionsByGroupUser.get(key);
                    if (userSessions != null) {
                        userSessions.remove(sessionId);
                        if (userSessions.isEmpty()) {
                            sessionsByGroupUser.remove(key);
                        }
                    }
                }
                Set<String> groupSessions = sessionsByGroup.get(groupId);
                if (groupSessions != null) {
                    groupSessions.remove(sessionId);
                    if (groupSessions.isEmpty()) {
                        sessionsByGroup.remove(groupId);
                    }
                }
            }
        }
    }

    public int revokeMember(UUID groupId, UUID userId) {
        Set<String> sessionIds = sessionsByGroupUser.remove(groupUserKey(groupId, userId));
        if (sessionIds == null || sessionIds.isEmpty()) {
            return 0;
        }
        int closed = 0;
        for (String sessionId : Set.copyOf(sessionIds)) {
            if (closeSession(sessionId)) {
                closed++;
            }
            removeSession(sessionId);
        }
        return closed;
    }

    public int revokeGroup(UUID groupId) {
        Set<String> sessionIds = sessionsByGroup.remove(groupId);
        if (sessionIds == null || sessionIds.isEmpty()) {
            return 0;
        }
        int closed = 0;
        for (String sessionId : Set.copyOf(sessionIds)) {
            if (closeSession(sessionId)) {
                closed++;
            }
            removeSession(sessionId);
        }
        return closed;
    }

    /** Closes a connection whose token has run out; does nothing if it is already gone. */
    public void closeExpired(String sessionId) {
        closeSession(sessionId, TOKEN_EXPIRED);
    }

    private boolean closeSession(String sessionId) {
        return closeSession(sessionId, ACCESS_REVOKED);
    }

    private boolean closeSession(String sessionId, CloseStatus status) {
        WebSocketSession session = sessionsById.get(sessionId);
        if (session == null || !session.isOpen()) {
            return false;
        }
        try {
            session.close(status);
            return true;
        } catch (IOException exception) {
            log.warn("Could not close WebSocket session {}: {}", sessionId, exception.getMessage());
            return false;
        }
    }

    private static String groupUserKey(UUID groupId, UUID userId) {
        return groupId + ":" + userId;
    }
}
