package com.example.chat.websocket;

import java.util.UUID;

import org.springframework.messaging.Message;
import org.springframework.messaging.MessageChannel;
import org.springframework.messaging.simp.stomp.StompCommand;
import org.springframework.messaging.simp.stomp.StompHeaderAccessor;
import org.springframework.messaging.support.ChannelInterceptor;
import org.springframework.messaging.support.MessageHeaderAccessor;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.stereotype.Component;

import com.example.chat.security.AuthenticatedUser;
import com.example.chat.security.CurrentUserProvider;

@Component
public class StompAuthenticationInterceptor implements ChannelInterceptor {
    private final JwtDecoder jwtDecoder;

    public StompAuthenticationInterceptor(JwtDecoder jwtDecoder) {
        this.jwtDecoder = jwtDecoder;
    }

    @Override
    public Message<?> preSend(Message<?> message, MessageChannel channel) {
        StompHeaderAccessor accessor = MessageHeaderAccessor.getAccessor(message, StompHeaderAccessor.class);
        if (accessor == null) {
            throw new AccessDeniedException("A valid STOMP frame is required");
        }
        if (accessor.getCommand() == StompCommand.CONNECT) {
            accessor.setUser(authenticate(accessor.getFirstNativeHeader("Authorization")));
        } else if (accessor.getCommand() != null
                && accessor.getCommand() != StompCommand.DISCONNECT
                && accessor.getUser() == null) {
            throw new AccessDeniedException("A valid STOMP CONNECT is required");
        }
        return message;
    }

    private AuthenticatedUser authenticate(String authorizationHeader) {
        if (authorizationHeader == null || !authorizationHeader.startsWith("Bearer ")) {
            throw new AccessDeniedException("A bearer token is required in STOMP CONNECT");
        }
        String token = authorizationHeader.substring("Bearer ".length()).trim();
        try {
            Jwt jwt = jwtDecoder.decode(token);
            UUID userId = UUID.fromString(jwt.getClaimAsString("userId"));
            String displayName = CurrentUserProvider.extractDisplayName(jwt);
            return new AuthenticatedUser(userId, displayName, token);
        } catch (RuntimeException exception) {
            // Never include token data or decoder details in the client-facing error.
            throw new AccessDeniedException("The STOMP bearer token is invalid or expired");
        }
    }
}
