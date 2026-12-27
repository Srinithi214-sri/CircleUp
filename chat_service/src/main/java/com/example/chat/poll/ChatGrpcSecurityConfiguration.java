package com.example.chat.poll;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.grpc.server.security.AuthenticationProcessInterceptor;
import org.springframework.grpc.server.security.GrpcSecurity;

/**
 * Allows internal ChatPollService RPCs through Spring's gRPC OAuth2 auto-config so
 * InternalTokenServerInterceptor validates them via x-internal-token.
 */
@Configuration
public class ChatGrpcSecurityConfiguration {

    @Bean
    AuthenticationProcessInterceptor chatGrpcSecurity(GrpcSecurity grpc) throws Exception {
        return grpc
                .authorizeRequests(requests -> requests
                        .methods("circleup.chat.ChatPollService/*").permitAll()
                        .allRequests().denyAll())
                .build();
    }
}
