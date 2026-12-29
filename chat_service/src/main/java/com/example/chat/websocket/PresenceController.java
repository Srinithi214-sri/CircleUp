package com.example.chat.websocket;

import org.springframework.messaging.handler.annotation.Header;
import org.springframework.messaging.handler.annotation.MessageMapping;
import org.springframework.messaging.handler.annotation.Payload;
import org.springframework.messaging.simp.SimpMessageHeaderAccessor;
import org.springframework.stereotype.Controller;

import jakarta.validation.Valid;

/**
 * The browser says when its tab is hidden or on screen again. A hidden tab still gets every message live,
 * but its user isn't reading, so they are notified like anyone who is away.
 */
@Controller
public class PresenceController {
    private final WebSocketSessionRegistry sessionRegistry;

    public PresenceController(WebSocketSessionRegistry sessionRegistry) {
        this.sessionRegistry = sessionRegistry;
    }

    @MessageMapping("/presence")
    public void presence(@Valid @Payload PresenceRequest request,
                         @Header(SimpMessageHeaderAccessor.SESSION_ID_HEADER) String sessionId) {
        sessionRegistry.setVisible(sessionId, request.visible());
    }
}
