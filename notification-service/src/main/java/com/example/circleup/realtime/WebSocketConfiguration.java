package com.example.circleup.realtime;

import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Lazy;
import org.springframework.messaging.simp.config.ChannelRegistration;
import org.springframework.messaging.simp.config.MessageBrokerRegistry;
import org.springframework.scheduling.TaskScheduler;
import org.springframework.web.socket.config.annotation.EnableWebSocketMessageBroker;
import org.springframework.web.socket.config.annotation.StompEndpointRegistry;
import org.springframework.web.socket.config.annotation.WebSocketMessageBrokerConfigurer;
import org.springframework.web.socket.config.annotation.WebSocketTransportRegistration;

import com.example.circleup.realtime.security.StompAuthInterceptor;
import com.example.circleup.realtime.security.StompErrorHandler;
import com.example.circleup.realtime.session.ConnectionRegistry;

//STOMP over WebSocket. STOMP is a small text protocol on top of the WebSocket: the browser CONNECTs,
//SUBSCRIBEs to destinations (like topics), and SENDs messages to destinations.
//
//  /notification/ws  where the browser opens the WebSocket (through the gateway: ws://localhost:9080/notification/ws)
//  /topic/...     shared destinations: everyone subscribed gets the message (one topic per group)
//  /queue/...     private destinations. A browser subscribes to /user/queue/x, and Spring gives
//                 each user their own copy of /queue/x, so only they receive what is sent to it.
//  /app/...       messages from the browser to this service (@MessageMapping methods, e.g. CallSignalController)
//
//The broker is Spring's simple in-memory one. That is enough because each copy of the service only
//delivers to its own connections; Valkey is what makes sure every copy hears about every message.
@Configuration
@EnableWebSocketMessageBroker
public class WebSocketConfiguration implements WebSocketMessageBrokerConfigurer {

    //Both sides promise to send something at least every 10 seconds. If nothing arrives for a while,
    //the other side is gone (laptop closed, network lost) and the connection is cleaned up.
    //It also keeps proxies, like the gateway, from closing a quiet connection.
    private static final long[] HEARTBEAT_MILLIS = {10_000, 10_000};

    private final StompAuthInterceptor stompAuthInterceptor;
    private final StompErrorHandler stompErrorHandler;
    private final ConnectionRegistry connectionRegistry;
    private final TaskScheduler heartbeatScheduler;
    private final String[] allowedOrigins;

    //@Lazy: messageBrokerTaskScheduler is created by Spring's WebSocket setup, which needs this class first
    public WebSocketConfiguration(StompAuthInterceptor stompAuthInterceptor,
                                  StompErrorHandler stompErrorHandler,
                                  ConnectionRegistry connectionRegistry,
                                  @Lazy @Qualifier("messageBrokerTaskScheduler") TaskScheduler heartbeatScheduler,
                                  @Value("${circleup.realtime.allowed-origins}") String[] allowedOrigins) {
        this.stompAuthInterceptor = stompAuthInterceptor;
        this.stompErrorHandler = stompErrorHandler;
        this.connectionRegistry = connectionRegistry;
        this.heartbeatScheduler = heartbeatScheduler;
        this.allowedOrigins = allowedOrigins;
    }

    @Override
    public void registerStompEndpoints(StompEndpointRegistry registry) {
        //Browsers send the page's address in the Origin header; other websites cannot open a connection.
        //Non-browser clients (tests, command-line tools) send no Origin and are let through to CONNECT.
        registry.addEndpoint("/notification/ws").setAllowedOriginPatterns(allowedOrigins);
        registry.setErrorHandler(stompErrorHandler);
    }

    @Override
    public void configureMessageBroker(MessageBrokerRegistry registry) {
        registry.enableSimpleBroker("/topic", "/queue")
                .setHeartbeatValue(HEARTBEAT_MILLIS)
                .setTaskScheduler(heartbeatScheduler);
        registry.setApplicationDestinationPrefixes("/app");
        registry.setUserDestinationPrefix("/user");
    }

    //Every frame from a browser passes StompAuthInterceptor first
    @Override
    public void configureClientInboundChannel(ChannelRegistration registration) {
        registration.interceptors(stompAuthInterceptor);
    }

    //Lets ConnectionRegistry see each connection, so it can close one when its token expires
    @Override
    public void configureWebSocketTransport(WebSocketTransportRegistration registration) {
        registration.addDecoratorFactory(connectionRegistry);
    }
}
