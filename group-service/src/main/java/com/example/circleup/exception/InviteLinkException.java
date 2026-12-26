package com.example.circleup.exception;

import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

//Why a personal invite link cannot be used. The problem details carry a "reason" the frontend switches on:
//  NOT_FOUND     404  no invite has this link (wrong, cancelled, or replaced by a newer invite)
//  USED          410  someone already joined with it
//  EXPIRED       410  it ran out
//  WRONG_ACCOUNT 403  it was emailed to someone else; "sentTo" shows the address, partly hidden
public class InviteLinkException extends ResponseStatusException {

    private InviteLinkException(HttpStatus status, String reason, String detail) {
        super(status, detail);
        getBody().setProperty("reason", reason);
    }

    public static InviteLinkException notFound() {
        return new InviteLinkException(HttpStatus.NOT_FOUND, "NOT_FOUND",
                "This invite link isn't valid. It may have been cancelled, or replaced by a newer invite.");
    }

    public static InviteLinkException used() {
        return new InviteLinkException(HttpStatus.GONE, "USED", "This invite has already been used.");
    }

    public static InviteLinkException expired() {
        return new InviteLinkException(HttpStatus.GONE, "EXPIRED", "This invite has expired.");
    }

    public static InviteLinkException wrongAccount(String maskedEmail) {
        InviteLinkException e = new InviteLinkException(HttpStatus.FORBIDDEN, "WRONG_ACCOUNT",
                "This invite was sent to " + maskedEmail + ". Log in with that email to join.");
        e.getBody().setProperty("sentTo", maskedEmail);
        return e;
    }
}
