package com.example.circleup.realtime.error;

import java.security.Principal;
import java.time.Duration;
import java.time.Instant;

import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.context.annotation.Lazy;
import org.springframework.messaging.simp.SimpMessageHeaderAccessor;
import org.springframework.messaging.simp.SimpMessageType;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.scheduling.TaskScheduler;
import org.springframework.stereotype.Component;

//Tells one connection about a problem without closing it, on /user/queue/errors.
//
//Why not a STOMP ERROR frame: Spring closes the connection after every ERROR frame (the STOMP spec says so).
//That is right for a bad login, but a refused subscription is an everyday event (a group you just left,
//group-service busy for a moment), and it should not also cut off the user's calls and other updates.
@Component
public class SessionErrors {

    //A browser subscribes to /user/queue/errors right after connecting
    public static final String QUEUE = "/queue/errors";

    //Spring handles a browser's frames on several threads at once. A browser that sends
    //"SUBSCRIBE /user/queue/errors" and straight after a SUBSCRIBE we refuse could otherwise get the
    //refusal before its errors subscription exists, and never see it. A short wait avoids that.
    private static final Duration REFUSAL_DELAY = Duration.ofMillis(200);

    private final SimpMessagingTemplate messaging;
    private final TaskScheduler scheduler;

    //@Lazy: both are built by Spring's WebSocket setup, which needs the classes that use this one first
    public SessionErrors(@Lazy SimpMessagingTemplate messaging,
                         @Lazy @Qualifier("messageBrokerTaskScheduler") TaskScheduler scheduler) {
        this.messaging = messaging;
        this.scheduler = scheduler;
    }

    //Only the connection with this session id gets it, not the user's other tabs or devices
    public void sendSoon(Principal user, String sessionId, ProblemMessage problem) {
        scheduler.schedule(() -> send(user, sessionId, problem), Instant.now().plus(REFUSAL_DELAY));
    }

    private void send(Principal user, String sessionId, ProblemMessage problem) {
        SimpMessageHeaderAccessor headers = SimpMessageHeaderAccessor.create(SimpMessageType.MESSAGE);
        headers.setSessionId(sessionId);
        headers.setLeaveMutable(true);
        messaging.convertAndSendToUser(user.getName(), QUEUE, problem, headers.getMessageHeaders());
    }
}
