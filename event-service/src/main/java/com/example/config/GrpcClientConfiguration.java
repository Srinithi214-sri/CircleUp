package com.example.config;

import com.example.circleup.grpc.GroupMembershipGrpc;
import com.example.security.CurrentUserProvider;
import java.util.function.Supplier;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.grpc.client.GlobalClientInterceptor;
import org.springframework.grpc.client.ImportGrpcClients;
import org.springframework.grpc.client.interceptor.security.BearerTokenAuthenticationInterceptor;

@Configuration
@ImportGrpcClients(target = "groups", types = GroupMembershipGrpc.GroupMembershipBlockingStub.class)
public class GrpcClientConfiguration {
    @Bean
    @GlobalClientInterceptor
    public BearerTokenAuthenticationInterceptor forwardToken(CurrentUserProvider currentUserProvider) {
        Supplier<String> token = currentUserProvider::currentToken;
        return new BearerTokenAuthenticationInterceptor(token);
    }
}
