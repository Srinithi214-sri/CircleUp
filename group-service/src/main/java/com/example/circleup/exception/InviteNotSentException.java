package com.example.circleup.exception;

import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

//Problems with sending an invite email. The invite is not kept in either case.
public class InviteNotSentException extends ResponseStatusException {

    private InviteNotSentException(HttpStatus status, String detail) {
        super(status, detail);
    }

    //Gmail refused or did not answer -> 502
    public static InviteNotSentException emailFailed(String email) {
        return new InviteNotSentException(HttpStatus.BAD_GATEWAY,
                "The invite email to " + email + " couldn't be sent. Check the address and try again.");
    }

    //MAIL_USERNAME / MAIL_APP_PASSWORD are not set on this server -> 503
    public static InviteNotSentException emailNotSetUp() {
        return new InviteNotSentException(HttpStatus.SERVICE_UNAVAILABLE,
                "Email invites aren't set up on this server. Invite by phone, or share the circle's code.");
    }
}
