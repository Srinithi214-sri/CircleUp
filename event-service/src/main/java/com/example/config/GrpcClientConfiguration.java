package com.example.config;

import java.util.function.Supplier;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.grpc.client.GlobalClientInterceptor;
import org.springframework.grpc.client.ImportGrpcClients;
import org.springframework.grpc.client.interceptor.security.BearerTokenAuthenticationInterceptor;

import com.example.circleup.grpc.GroupMembershipGrpc;
import com.example.circleup.grpc.NotificationSenderGrpc;

// "groups" and "notifications" are the names used in application.properties for the two services' addresses
@Configuration
@ImportGrpcClients(target = "groups", types = GroupMembershipGrpc.GroupMembershipBlockingStub.class)
@ImportGrpcClients(target = "notifications", types = NotificationSenderGrpc.NotificationSenderBlockingStub.class)
public class GrpcClientConfiguration {

    // Sends the current user's token with every gRPC call we make, so the other services know who is asking
    @Bean
    @GlobalClientInterceptor
    public BearerTokenAuthenticationInterceptor forwardToken() {
        Supplier<String> token = CurrentUser::token;
        return new BearerTokenAuthenticationInterceptor(token);
    }
}
