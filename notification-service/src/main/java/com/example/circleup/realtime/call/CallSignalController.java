package com.example.circleup.realtime.call;

import java.security.Principal;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.messaging.converter.MessageConversionException;
import org.springframework.messaging.handler.annotation.MessageExceptionHandler;
import org.springframework.messaging.handler.annotation.MessageMapping;
import org.springframework.messaging.handler.annotation.Payload;
import org.springframework.messaging.simp.annotation.SendToUser;
import org.springframework.stereotype.Controller;

import com.example.circleup.realtime.error.ProblemMessage;
import com.example.circleup.realtime.security.StompPrincipal;
import com.example.circleup.realtime.security.StompRejectedException;

//Like a REST controller, but for STOMP: a browser SENDs to /app/call.signal and handle() runs.
//
//It never trusts the message to say who sent it: fromUserId is the id from the connection's token.
//It stores nothing: call records and history belong to the Call service and its REST API.
@Controller
public class CallSignalController {

    private static final Logger log = LoggerFactory.getLogger(CallSignalController.class);

    private final CallSignalRelay relay;

    public CallSignalController(CallSignalRelay relay) {
        this.relay = relay;
    }

    @MessageMapping("/call.signal")
    public void handle(@Payload CallSignal signal, Principal principal) {
        if (signal.toUserId() == null || signal.kind() == null) {
            throw new StompRejectedException(HttpStatus.BAD_REQUEST, "A call signal needs toUserId and kind.");
        }
        //StompAuthInterceptor only lets connections with a checked token send, so this is always a StompPrincipal
        StompPrincipal sender = (StompPrincipal) principal;
        relay.send(new RelayedCallSignal(sender.userId(), signal.toUserId(), signal.kind(), signal.data()));
    }

    //Problems with a signal go back to the sender's own connection only, on /user/queue/errors,
    //instead of an ERROR frame: the connection stays usable and the browser can try again
    @MessageExceptionHandler
    @SendToUser(destinations = "/queue/errors", broadcast = false)
    public ProblemMessage handleError(Exception e) {
        if (e instanceof StompRejectedException rejection) {
            return ProblemMessage.of(rejection.getStatus(), rejection.getMessage());
        }
        if (e instanceof MessageConversionException) {
            return ProblemMessage.of(HttpStatus.BAD_REQUEST, "That call signal can't be read. Send JSON with "
                    + "toUserId (a user id) and kind (RING, ACCEPT, DECLINE, OFFER, ANSWER, ICE_CANDIDATE or HANG_UP).");
        }
        log.error("Could not relay a call signal", e);
        return ProblemMessage.of(HttpStatus.INTERNAL_SERVER_ERROR, "Something went wrong on our side. Try again.");
    }
}
