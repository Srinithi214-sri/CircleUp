package com.circleup.call_service;

import java.util.UUID;

import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

// Each circle has one call room. The first person to join starts the call; it ends when everyone leaves
// (see Calls).
// The voice and video go between the browsers and LiveKit, never through this service.
@RestController
public class CallController {

    public record JoinResponse(String url, String token) {
    }

    private final GroupMembershipClient groups;
    private final LiveKitTokens liveKitTokens;
    private final Calls calls;

    public CallController(GroupMembershipClient groups, LiveKitTokens liveKitTokens, Calls calls) {
        this.groups = groups;
        this.liveKitTokens = liveKitTokens;
        this.calls = calls;
    }

    /** What the browser needs to join the circle's call. Members of the circle only. */
    @PostMapping("/calls/{groupId}/join")
    public JoinResponse join(@PathVariable UUID groupId, @AuthenticationPrincipal Jwt jwt) {
        UUID userId = UUID.fromString(jwt.getClaimAsString(SecurityConfig.USER_ID_CLAIM));
        if (!groups.isMember(groupId, userId, jwt.getTokenValue())) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Only members of this circle can join its call");
        }
        String name = jwt.getClaimAsString("name");
        if (name == null || name.isBlank()) {
            name = "Member";
        }
        String token = liveKitTokens.create(groupId, userId, name);
        calls.joining(groupId, userId, name, jwt.getTokenValue());
        return new JoinResponse(liveKitTokens.url(), token);
    }
}
