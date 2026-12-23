package com.example.circleup.realtime.security;

import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.springframework.http.HttpStatus;
import org.springframework.messaging.Message;
import org.springframework.messaging.MessageChannel;
import org.springframework.messaging.simp.stomp.StompHeaderAccessor;
import org.springframework.messaging.support.ChannelInterceptor;
import org.springframework.messaging.support.MessageHeaderAccessor;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtException;
import org.springframework.stereotype.Component;

import com.example.circleup.realtime.error.ProblemMessage;
import com.example.circleup.realtime.error.SessionErrors;
import com.example.circleup.realtime.membership.MembershipChecker;
import com.example.circleup.realtime.session.TokenExpiry;

//Looks at every frame a browser sends, before Spring acts on it. This is where all the access rules live:
//
//  CONNECT    needs "Authorization: Bearer <token>". The token is checked exactly like group-service does
//             (signature, expiry, a UUID userId claim), and the user's id becomes the connection's identity.
//  SUBSCRIBE  /user/queue/...           always allowed: Spring turns it into this user's own private queue
//             /topic/groups/{groupId}   only for members of that group (asked to group-service, see MembershipChecker)
//             anything else             refused
//  SEND       only to /app/... (handled by our @MessageMapping methods). Without this rule a browser could
//             send straight to /topic/groups/{id} and talk to a group it is not in.
//
//Two ways of saying no:
//  - a bad CONNECT or SEND throws StompRejectedException: StompErrorHandler sends a STOMP ERROR frame and
//    Spring closes the connection. These mean "not logged in" or a misbehaving client.
//  - a refused SUBSCRIBE is dropped and explained on /user/queue/errors (SessionErrors). The connection stays
//    open, because being refused one group is normal and must not cut off calls and other updates.
@Component
public class StompAuthInterceptor implements ChannelInterceptor {

    //A group id in its usual lowercase form (that is how the other services write it, so it is what we publish to)
    private static final Pattern GROUP_TOPIC = Pattern.compile("/topic/groups/([0-9a-f-]{36})");
    private static final String USER_QUEUES = "/user/queue/";
    private static final String APP_DESTINATIONS = "/app/";

    private final JwtDecoder jwtDecoder;
    private final MembershipChecker membershipChecker;
    private final TokenExpiry tokenExpiry;
    private final SessionErrors sessionErrors;

    public StompAuthInterceptor(JwtDecoder jwtDecoder, MembershipChecker membershipChecker, TokenExpiry tokenExpiry,
                                SessionErrors sessionErrors) {
        this.jwtDecoder = jwtDecoder;
        this.membershipChecker = membershipChecker;
        this.tokenExpiry = tokenExpiry;
        this.sessionErrors = sessionErrors;
    }

    @Override
    public Message<?> preSend(Message<?> message, MessageChannel channel) {
        StompHeaderAccessor accessor = MessageHeaderAccessor.getAccessor(message, StompHeaderAccessor.class);
        //Heartbeats have no command, and need no checks
        if (accessor == null || accessor.getCommand() == null) {
            return message;
        }
        switch (accessor.getCommand()) {
            case CONNECT, STOMP -> authenticate(accessor);
            case SUBSCRIBE -> {
                StompPrincipal user = requireUser(accessor);
                try {
                    checkSubscribe(accessor, user);
                } catch (StompRejectedException refusal) {
                    sessionErrors.sendSoon(user, accessor.getSessionId(), ProblemMessage.of(
                            refusal.getStatus(), refusal.getMessage(), accessor.getDestination()));
                    //null: the frame goes no further, so the subscription is never made
                    return null;
                }
            }
            case SEND -> checkSend(accessor);
            default -> {
                //UNSUBSCRIBE, DISCONNECT, ACK...: nothing to protect
            }
        }
        return message;
    }

    private void authenticate(StompHeaderAccessor accessor) {
        String header = firstHeader(accessor, "Authorization");
        if (header == null || !header.regionMatches(true, 0, "Bearer ", 0, 7)) {
            throw new StompRejectedException(HttpStatus.UNAUTHORIZED,
                    "Log in first, then connect with the header Authorization: Bearer <your token>.");
        }

        Jwt jwt;
        try {
            jwt = jwtDecoder.decode(header.substring(7).trim());
        } catch (JwtException e) {
            //Wrong signature, expired, no userId...: the browser only needs to know it must log in again
            throw new StompRejectedException(HttpStatus.UNAUTHORIZED,
                    "Your login has expired or is not valid. Log in again, then reconnect.");
        }

        //The validator in SecurityConfiguration has already checked that userId is a UUID
        StompPrincipal user = new StompPrincipal(
                UUID.fromString(jwt.getClaimAsString("userId")), jwt.getTokenValue(), jwt.getExpiresAt());
        //From here on Spring treats every frame on this connection as coming from this user
        accessor.setUser(user);
        tokenExpiry.closeWhenExpired(accessor.getSessionId(), jwt.getExpiresAt());
    }

    private void checkSubscribe(StompHeaderAccessor accessor, StompPrincipal user) {
        String destination = accessor.getDestination();
        if (destination != null && destination.startsWith(USER_QUEUES)) {
            return;
        }

        UUID groupId = destination == null ? null : groupIdIn(destination);
        if (groupId == null) {
            throw new StompRejectedException(HttpStatus.FORBIDDEN, "You can't subscribe to " + destination
                    + ". Use /topic/groups/{groupId} or a /user/queue/ destination.");
        }

        switch (membershipChecker.check(groupId, user)) {
            case MEMBER -> {
            }
            case NOT_MEMBER -> throw new StompRejectedException(HttpStatus.FORBIDDEN,
                    "You're not a member of this group.");
            case UNAVAILABLE -> throw new StompRejectedException(HttpStatus.SERVICE_UNAVAILABLE,
                    "Your group membership can't be checked right now. Try again in a moment.");
        }
    }

    private void checkSend(StompHeaderAccessor accessor) {
        requireUser(accessor);
        String destination = accessor.getDestination();
        if (destination == null || !destination.startsWith(APP_DESTINATIONS)) {
            throw new StompRejectedException(HttpStatus.FORBIDDEN,
                    "You can only send to /app/ destinations, such as /app/call.signal.");
        }
    }

    //A browser that skipped CONNECT (or whose CONNECT was refused) has no user
    private static StompPrincipal requireUser(StompHeaderAccessor accessor) {
        if (accessor.getUser() instanceof StompPrincipal user) {
            return user;
        }
        throw new StompRejectedException(HttpStatus.UNAUTHORIZED, "Connect with your login token first.");
    }

    //The group id, only if the destination is exactly /topic/groups/{a group id in lowercase}
    private static UUID groupIdIn(String destination) {
        Matcher matcher = GROUP_TOPIC.matcher(destination);
        if (!matcher.matches()) {
            return null;
        }
        try {
            UUID groupId = UUID.fromString(matcher.group(1));
            return groupId.toString().equals(matcher.group(1)) ? groupId : null;
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    //STOMP header names are case-sensitive, and some clients send them in lower case
    private static String firstHeader(StompHeaderAccessor accessor, String name) {
        String value = accessor.getFirstNativeHeader(name);
        return value != null ? value : accessor.getFirstNativeHeader(name.toLowerCase());
    }
}
