package com.example.circleup.realtime.security;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.messaging.Message;
import org.springframework.messaging.simp.stomp.StompCommand;
import org.springframework.messaging.simp.stomp.StompHeaderAccessor;
import org.springframework.messaging.support.MessageBuilder;
import org.springframework.stereotype.Component;
import org.springframework.util.MimeTypeUtils;
import org.springframework.web.socket.messaging.StompSubProtocolErrorHandler;

import com.example.circleup.realtime.error.ProblemMessage;

import tools.jackson.databind.json.JsonMapper;

//Builds the STOMP ERROR frame a browser gets when a frame is refused in a way that ends the connection:
//a CONNECT without a valid token, or a SEND to a destination browsers may not use.
//  header "message": the reason, in words a person can read
//  body:             the same reason as RFC 9457 problem details (JSON), like the other services' errors
//Spring closes the connection right after sending it, as the STOMP spec requires.
//(Refused subscriptions do not come here: see SessionErrors.)
@Component
public class StompErrorHandler extends StompSubProtocolErrorHandler {

    private static final Logger log = LoggerFactory.getLogger(StompErrorHandler.class);

    private final JsonMapper jsonMapper;

    public StompErrorHandler(JsonMapper jsonMapper) {
        this.jsonMapper = jsonMapper;
    }

    @Override
    public Message<byte[]> handleClientMessageProcessingError(Message<byte[]> clientMessage, Throwable ex) {
        StompRejectedException rejection = findRejection(ex);
        ProblemMessage problem;
        if (rejection != null) {
            problem = ProblemMessage.of(rejection.getStatus(), rejection.getMessage());
        } else {
            //Not one of our own refusals: a bug or an outage, so log it, and tell the browser nothing internal
            log.error("Could not handle a frame from a browser", ex);
            problem = ProblemMessage.of(HttpStatus.INTERNAL_SERVER_ERROR,
                    "Something went wrong on our side. Reconnect and try again.");
        }

        StompHeaderAccessor error = StompHeaderAccessor.create(StompCommand.ERROR);
        error.setMessage(problem.detail());
        error.setContentType(MimeTypeUtils.APPLICATION_JSON);
        //If the browser asked for a receipt, the error answers that frame
        if (clientMessage != null) {
            String receipt = StompHeaderAccessor.wrap(clientMessage).getReceipt();
            if (receipt != null) {
                error.setReceiptId(receipt);
            }
        }
        return MessageBuilder.createMessage(jsonMapper.writeValueAsBytes(problem), error.getMessageHeaders());
    }

    //Spring wraps exceptions from interceptors, so look through the causes
    private static StompRejectedException findRejection(Throwable ex) {
        for (Throwable t = ex; t != null; t = t.getCause()) {
            if (t instanceof StompRejectedException rejection) {
                return rejection;
            }
        }
        return null;
    }
}
