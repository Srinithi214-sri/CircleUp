package com.example.circleup.realtime.error;

import org.springframework.http.HttpStatus;

import com.fasterxml.jackson.annotation.JsonInclude;

//The RFC 9457 "problem details" shape the other services use for their errors, reused for errors sent
//over the WebSocket: in the body of STOMP ERROR frames, and on /user/queue/errors.
//  {"type": "about:blank", "title": "Forbidden", "status": 403,
//   "detail": "You're not a member of this group.", "instance": "/topic/groups/..."}
//instance says which destination the problem is about, when there is one.
@JsonInclude(JsonInclude.Include.NON_NULL)
public record ProblemMessage(String type, String title, int status, String detail, String instance) {

    public static ProblemMessage of(HttpStatus status, String detail) {
        return of(status, detail, null);
    }

    public static ProblemMessage of(HttpStatus status, String detail, String instance) {
        return new ProblemMessage("about:blank", status.getReasonPhrase(), status.value(), detail, instance);
    }
}
