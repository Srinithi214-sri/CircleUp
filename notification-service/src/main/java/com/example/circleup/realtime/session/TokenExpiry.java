package com.example.circleup.realtime.session;

import java.time.Instant;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ScheduledFuture;

import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.context.annotation.Lazy;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.TaskScheduler;
import org.springframework.stereotype.Component;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.messaging.SessionDisconnectEvent;

//Closes a connection when the token it was opened with expires.
//
//Why: a WebSocket can stay open for hours, but tokens last one hour. After that, group-service refuses
//the user's token, so every new group subscription would fail while the connection still looked fine.
//Closing it with a clear reason lets the browser log in again and reconnect with a fresh token.
@Component
public class TokenExpiry {

    //4000-4999 are free for applications to use. The browser sees this code and reason in its close event.
    public static final CloseStatus TOKEN_EXPIRED = new CloseStatus(4001, "Your login has expired. Log in again.");

    private final ConnectionRegistry connections;
    private final TaskScheduler scheduler;
    private final Map<String, ScheduledFuture<?>> timers = new ConcurrentHashMap<>();

    //@Lazy: Spring creates messageBrokerTaskScheduler after the WebSocket configuration that needs this class
    public TokenExpiry(ConnectionRegistry connections,
                       @Lazy @Qualifier("messageBrokerTaskScheduler") TaskScheduler scheduler) {
        this.connections = connections;
        this.scheduler = scheduler;
    }

    public void closeWhenExpired(String sessionId, Instant expiresAt) {
        if (sessionId == null || expiresAt == null) {
            return;
        }
        ScheduledFuture<?> timer = scheduler.schedule(() -> {
            timers.remove(sessionId);
            connections.close(sessionId, TOKEN_EXPIRED);
        }, expiresAt);
        ScheduledFuture<?> previous = timers.put(sessionId, timer);
        if (previous != null) {
            previous.cancel(false);
        }
    }

    //The browser left first: forget its timer
    @EventListener
    public void onDisconnect(SessionDisconnectEvent event) {
        ScheduledFuture<?> timer = timers.remove(event.getSessionId());
        if (timer != null) {
            timer.cancel(false);
        }
    }
}
