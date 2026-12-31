package com.example.chat.websocket;

import java.util.UUID;

import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.context.annotation.Lazy;
import org.springframework.messaging.Message;
import org.springframework.messaging.MessageChannel;
import org.springframework.messaging.simp.stomp.StompCommand;
import org.springframework.messaging.simp.stomp.StompHeaderAccessor;
import org.springframework.messaging.support.ChannelInterceptor;
import org.springframework.messaging.support.MessageHeaderAccessor;
import org.springframework.scheduling.TaskScheduler;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.stereotype.Component;

import com.example.chat.security.AuthenticatedUser;
import com.example.chat.security.CurrentUserProvider;

@Component
public class StompAuthenticationInterceptor implements ChannelInterceptor {
    private final JwtDecoder jwtDecoder;
    private final WebSocketSessionRegistry sessionRegistry;
    private final TaskScheduler scheduler;

    // @Lazy: Spring creates messageBrokerTaskScheduler after the WebSocket configuration that needs this class
    public StompAuthenticationInterceptor(JwtDecoder jwtDecoder,
                                          WebSocketSessionRegistry sessionRegistry,
                                          @Lazy @Qualifier("messageBrokerTaskScheduler") TaskScheduler scheduler) {
        this.jwtDecoder = jwtDecoder;
        this.sessionRegistry = sessionRegistry;
        this.scheduler = scheduler;
    }

    @Override
    public Message<?> preSend(Message<?> message, MessageChannel channel) {
        StompHeaderAccessor accessor = MessageHeaderAccessor.getAccessor(message, StompHeaderAccessor.class);
        if (accessor == null) {
            throw new AccessDeniedException("A valid STOMP frame is required");
        }
        if (accessor.getCommand() == StompCommand.CONNECT) {
            accessor.setUser(authenticate(accessor.getFirstNativeHeader("Authorization"), accessor.getSessionId()));
        } else if (accessor.getCommand() != null
                && accessor.getCommand() != StompCommand.DISCONNECT
                && accessor.getUser() == null) {
            throw new AccessDeniedException("A valid STOMP CONNECT is required");
        }
        return message;
    }

    private AuthenticatedUser authenticate(String authorizationHeader, String sessionId) {
        if (authorizationHeader == null || !authorizationHeader.startsWith("Bearer ")) {
            throw new AccessDeniedException("A bearer token is required in STOMP CONNECT");
        }
        String token = authorizationHeader.substring("Bearer ".length()).trim();
        try {
            Jwt jwt = jwtDecoder.decode(token);
            UUID userId = UUID.fromString(jwt.getClaimAsString("userId"));
            String displayName = CurrentUserProvider.extractDisplayName(jwt);
            String role = CurrentUserProvider.extractRole(jwt);
            // The token is forwarded to other services for as long as the connection lasts, so the
            // connection must not outlive it. The browser reconnects with a new one.
            if (sessionId != null && jwt.getExpiresAt() != null) {
                scheduler.schedule(() -> sessionRegistry.closeExpired(sessionId), jwt.getExpiresAt());
            }
            return new AuthenticatedUser(userId, displayName, role, token);
        } catch (RuntimeException exception) {
            // Never include token data or decoder details in the client-facing error.
            throw new AccessDeniedException("The STOMP bearer token is invalid or expired");
        }
    }
}
