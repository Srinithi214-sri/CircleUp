package com.circleup.call_service;

import java.util.UUID;

import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;

// Each circle has one call room. The first person to join starts the call; it ends when everyone leaves
// (see CallService).
// The voice and video go between the browsers and LiveKit, never through this service.
@RestController
public class CallController {

    public record JoinResponse(UUID callId, String url, String token) {
    }

    private final CallService callService;

    public CallController(CallService callService) {
        this.callService = callService;
    }

    /** What the browser needs to join the circle's call. Members of the circle only. */
    @PostMapping("/calls/{groupId}/join")
    public JoinResponse join(@PathVariable UUID groupId, @AuthenticationPrincipal Jwt jwt) {
        UUID userId = UUID.fromString(jwt.getClaimAsString(SecurityConfig.USER_ID_CLAIM));
        String name = jwt.getClaimAsString("name");
        if (name == null || name.isBlank()) {
            name = "Member";
        }
        CallService.CallSessionResponse call = callService.joinCircleCall(groupId, userId, name, jwt.getTokenValue());
        return new JoinResponse(call.callId(), call.url(), call.token());
    }
}
