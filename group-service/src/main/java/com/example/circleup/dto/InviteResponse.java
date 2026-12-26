package com.example.circleup.dto;

import java.time.Instant;
import java.util.UUID;

import com.example.circleup.model.GroupInvite;
import com.example.circleup.model.InviteChannel;
import com.fasterxml.jackson.annotation.JsonInclude;

//One personal invite, for the owner and admins.
//link is only sent once, in the answer that creates a phone invite: the inviter needs it to send the message.
//An email invite's link is never shown to the inviter, so only the person it was sent to can use it.
public record InviteResponse(
        UUID inviteId,
        InviteChannel channel,
        String recipient,
        String invitedByName,
        Instant createdAt,
        Instant expiresAt,
        boolean expired,
        @JsonInclude(JsonInclude.Include.NON_NULL) String link) {

    public static InviteResponse from(GroupInvite invite, Instant now, String link) {
        return new InviteResponse(invite.getInviteId(), invite.getChannel(), invite.getRecipient(),
                invite.getInvitedByName(), invite.getCreatedAt(), invite.getExpiresAt(), invite.isExpired(now), link);
    }
}
