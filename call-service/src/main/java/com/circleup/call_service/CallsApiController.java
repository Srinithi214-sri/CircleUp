package com.circleup.call_service;

import java.util.List;
import java.util.UUID;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class CallsApiController {
    private final CallService callService;

    public CallsApiController(CallService callService) {
        this.callService = callService;
    }

    /** Lists active calls the authenticated user is allowed to join (optional groupId filter). */
    @GetMapping("/api/calls/active")
    public List<CallService.ActiveCallResponse> active(
            @RequestParam(required = false) UUID groupId, @AuthenticationPrincipal Jwt jwt) {
        return callService.getActiveCalls(userId(jwt), groupId, jwt.getTokenValue());
    }

    /** Paginated call history for the authenticated user, newest first. */
    @GetMapping("/api/calls/history")
    public CallService.CallHistoryPageResponse history(
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size,
            @AuthenticationPrincipal Jwt jwt) {
        return callService.getCallHistory(userId(jwt), page, size);
    }

    /** Starts an event call (event creator only) or returns the already-active one. */
    @PostMapping("/api/events/{eventId}/calls")
    public ResponseEntity<CallService.CallSessionResponse> startOrGet(
            @PathVariable UUID eventId, @AuthenticationPrincipal Jwt jwt) {
        UUID userId = userId(jwt);
        String name = displayName(jwt);
        CallService.CallSessionResponse response =
                callService.startEventCall(eventId, userId, name, jwt.getTokenValue());
        return ResponseEntity.status(response.created() ? HttpStatus.CREATED : HttpStatus.OK).body(response);
    }

    /** Joins an active call: members of the circle, and for an event call only with a YES (or as its creator). */
    @PostMapping("/api/calls/{callId}/join")
    public CallService.CallSessionResponse join(
            @PathVariable UUID callId, @AuthenticationPrincipal Jwt jwt) {
        return callService.joinCall(callId, userId(jwt), displayName(jwt), jwt.getTokenValue());
    }

    /** Leaves an active call. Auto-ends when nobody remains. */
    @PostMapping("/api/calls/{callId}/leave")
    public CallService.CallSessionResponse leave(
            @PathVariable UUID callId, @AuthenticationPrincipal Jwt jwt) {
        return callService.leaveCall(callId, userId(jwt));
    }

    /** Ends an active event call immediately. Host only. */
    @PostMapping("/api/calls/{callId}/end")
    public CallService.CallSessionResponse end(
            @PathVariable UUID callId, @AuthenticationPrincipal Jwt jwt) {
        return callService.endCall(callId, userId(jwt));
    }

    private static UUID userId(Jwt jwt) {
        return UUID.fromString(jwt.getClaimAsString(SecurityConfig.USER_ID_CLAIM));
    }

    private static String displayName(Jwt jwt) {
        String name = jwt.getClaimAsString("name");
        return name == null || name.isBlank() ? "Member" : name.trim();
    }
}
