package com.example.chat.websocket;

import java.util.List;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Lazy;
import org.springframework.messaging.simp.config.ChannelRegistration;
import org.springframework.messaging.simp.config.MessageBrokerRegistry;
import org.springframework.scheduling.TaskScheduler;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.WebSocketHandler;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.config.annotation.EnableWebSocketMessageBroker;
import org.springframework.web.socket.config.annotation.StompEndpointRegistry;
import org.springframework.web.socket.config.annotation.WebSocketMessageBrokerConfigurer;
import org.springframework.web.socket.config.annotation.WebSocketTransportRegistration;
import org.springframework.web.socket.handler.WebSocketHandlerDecorator;

@Configuration
@EnableWebSocketMessageBroker
public class WebSocketConfiguration implements WebSocketMessageBrokerConfigurer {
    // Both sides send something at least every 10 seconds. Without this the gateway closes a quiet
    // connection after 60 seconds.
    private static final long[] HEARTBEAT_MILLIS = {10_000, 10_000};

    private final StompAuthenticationInterceptor authenticationInterceptor;
    private final GroupSubscriptionAuthorizationInterceptor subscriptionAuthorizationInterceptor;
    private final WebSocketSessionRegistry sessionRegistry;
    private final TaskScheduler heartbeatScheduler;
    private final List<String> allowedOrigins;

    public WebSocketConfiguration(StompAuthenticationInterceptor authenticationInterceptor,
                                  GroupSubscriptionAuthorizationInterceptor subscriptionAuthorizationInterceptor,
                                  @Autowired(required = false) WebSocketSessionRegistry sessionRegistry,
                                  @Lazy @Qualifier("messageBrokerTaskScheduler") TaskScheduler heartbeatScheduler,
                                  @Value("${chat.websocket.allowed-origins}") List<String> allowedOrigins) {
        this.authenticationInterceptor = authenticationInterceptor;
        this.subscriptionAuthorizationInterceptor = subscriptionAuthorizationInterceptor;
        this.sessionRegistry = sessionRegistry;
        this.heartbeatScheduler = heartbeatScheduler;
        this.allowedOrigins = allowedOrigins;
    }

    @Override
    public void registerStompEndpoints(StompEndpointRegistry registry) {
        registry.addEndpoint("/chat/ws").setAllowedOrigins(allowedOrigins.toArray(String[]::new));
    }

    @Override
    public void configureMessageBroker(MessageBrokerRegistry registry) {
        registry.setApplicationDestinationPrefixes("/app");
        registry.enableSimpleBroker("/topic", "/queue")
                .setHeartbeatValue(HEARTBEAT_MILLIS)
                .setTaskScheduler(heartbeatScheduler);
        registry.setUserDestinationPrefix("/user");
    }

    @Override
    public void configureClientInboundChannel(ChannelRegistration registration) {
        registration.interceptors(authenticationInterceptor, subscriptionAuthorizationInterceptor);
    }

    @Override
    public void configureWebSocketTransport(WebSocketTransportRegistration registration) {
        if (sessionRegistry == null) {
            return;
        }
        registration.addDecoratorFactory(handler -> new WebSocketHandlerDecorator(handler) {
            @Override
            public void afterConnectionEstablished(WebSocketSession session) throws Exception {
                sessionRegistry.registerSession(session);
                super.afterConnectionEstablished(session);
            }

            @Override
            public void afterConnectionClosed(WebSocketSession session, CloseStatus closeStatus) throws Exception {
                sessionRegistry.removeSession(session.getId());
                super.afterConnectionClosed(session, closeStatus);
            }
        });
    }
}
