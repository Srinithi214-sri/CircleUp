package com.example.circleup.controller;

import java.util.List;
import java.util.UUID;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import com.example.circleup.dto.CreateInviteRequest;
import com.example.circleup.dto.GroupResponse;
import com.example.circleup.dto.InviteResponse;
import com.example.circleup.service.InviteService;

import jakarta.validation.Valid;

//Personal invites (see InviteService). Every path starts with /groups, so the gateway's existing
//"group-service" route already sends them here.
@RestController
public class InviteController {

    private final InviteService inviteService;

    public InviteController(InviteService inviteService) {
        this.inviteService = inviteService;
    }

    //Invite one person by email ({"email": "..."}) or phone ({"phone": "+91 ..."}). Owner and admins.
    @PostMapping("/groups/{id}/invites")
    @ResponseStatus(HttpStatus.CREATED)
    public InviteResponse invite(@PathVariable UUID id,
                                 @AuthenticationPrincipal Jwt jwt,
                                 @Valid @RequestBody CreateInviteRequest request) {
        return inviteService.invite(id, userId(jwt), jwt.getClaimAsString("name"), request);
    }

    //The invites nobody has used yet. Owner and admins.
    @GetMapping("/groups/{id}/invites")
    public List<InviteResponse> openInvites(@PathVariable UUID id, @AuthenticationPrincipal Jwt jwt) {
        return inviteService.openInvites(id, userId(jwt));
    }

    //Cancel an invite: its link stops working. Owner and admins.
    @DeleteMapping("/groups/{id}/invites/{inviteId}")
    public ResponseEntity<Void> cancel(@PathVariable UUID id,
                                       @PathVariable UUID inviteId,
                                       @AuthenticationPrincipal Jwt jwt) {
        inviteService.cancel(id, userId(jwt), inviteId);
        return ResponseEntity.noContent().build();
    }

    //Join with a personal invite link (/invite/<token> in the frontend). The token's subject is the
    //account's email, which an email invite must match.
    @PostMapping("/groups/invites/{token}/accept")
    public GroupResponse accept(@PathVariable String token, @AuthenticationPrincipal Jwt jwt) {
        return GroupResponse.from(
                inviteService.accept(token, userId(jwt), jwt.getSubject(), jwt.getClaimAsString("name")));
    }

    private static UUID userId(Jwt jwt) {
        return UUID.fromString(jwt.getClaimAsString("userId"));
    }
}
