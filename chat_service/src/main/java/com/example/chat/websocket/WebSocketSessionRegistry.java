package com.example.chat.websocket;

import java.io.IOException;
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

    private final ConcurrentHashMap<String, WebSocketSession> sessionsById = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, UUID> userBySessionId = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, Set<UUID>> groupsBySessionId = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, Set<String>> sessionsByGroupUser = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<UUID, Set<String>> sessionsByGroup = new ConcurrentHashMap<>();

    public void registerSession(WebSocketSession session) {
        if (session != null && session.getId() != null) {
            sessionsById.put(session.getId(), session);
        }
    }

    public void registerSubscription(String sessionId, UUID groupId, UUID userId) {
        if (sessionId == null || groupId == null || userId == null) {
            return;
        }
        userBySessionId.put(sessionId, userId);
        groupsBySessionId.computeIfAbsent(sessionId, ignored -> ConcurrentHashMap.newKeySet()).add(groupId);
        sessionsByGroupUser.computeIfAbsent(groupUserKey(groupId, userId), ignored -> ConcurrentHashMap.newKeySet())
                .add(sessionId);
        sessionsByGroup.computeIfAbsent(groupId, ignored -> ConcurrentHashMap.newKeySet()).add(sessionId);
    }

    public void removeSession(String sessionId) {
        if (sessionId == null) {
            return;
        }
        sessionsById.remove(sessionId);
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

    private boolean closeSession(String sessionId) {
        WebSocketSession session = sessionsById.get(sessionId);
        if (session == null || !session.isOpen()) {
            return false;
        }
        try {
            session.close(ACCESS_REVOKED);
            return true;
        } catch (IOException exception) {
            log.warn("Could not close revoked WebSocket session {}: {}", sessionId, exception.getMessage());
            return false;
        }
    }

    private static String groupUserKey(UUID groupId, UUID userId) {
        return groupId + ":" + userId;
    }
}
