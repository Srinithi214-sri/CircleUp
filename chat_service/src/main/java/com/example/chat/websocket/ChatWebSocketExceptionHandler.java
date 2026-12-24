package com.example.chat.websocket;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.messaging.handler.annotation.MessageExceptionHandler;
import org.springframework.messaging.simp.annotation.SendToUser;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ControllerAdvice;

import com.example.chat.exception.ChatException;

@ControllerAdvice
public class ChatWebSocketExceptionHandler {
    private static final Logger log = LoggerFactory.getLogger(ChatWebSocketExceptionHandler.class);

    public record StompError(String code, String message) { }

    @MessageExceptionHandler(MethodArgumentNotValidException.class)
    @SendToUser(value = "/queue/errors", broadcast = false)
    public StompError invalidMessage(MethodArgumentNotValidException exception) {
        return new StompError("INVALID_MESSAGE", "Message content is empty or too long");
    }

    @MessageExceptionHandler(ChatException.class)
    @SendToUser(value = "/queue/errors", broadcast = false)
    public StompError chatException(ChatException exception) {
        return new StompError(exception.code(), exception.getMessage());
    }

    @MessageExceptionHandler(Exception.class)
    @SendToUser(value = "/queue/errors", broadcast = false)
    public StompError unexpected(Exception exception) {
        log.error("Unexpected error handling STOMP chat request", exception);
        return new StompError("INTERNAL_ERROR", "The chat request could not be completed");
    }
}
