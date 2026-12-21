package com.example.circleup.config;

import java.util.function.Supplier;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.grpc.client.GlobalClientInterceptor;
import org.springframework.grpc.client.ImportGrpcClients;
import org.springframework.grpc.client.interceptor.security.BearerTokenAuthenticationInterceptor;

import com.example.circleup.grpc.GroupMembershipGrpc;

//"groups" is the name used in application.properties for group-service's address
@Configuration
@ImportGrpcClients(target = "groups", types = GroupMembershipGrpc.GroupMembershipBlockingStub.class)
public class GrpcClientConfiguration {

    //Sends the current user's token with every gRPC call we make, so group-service knows who is asking
    @Bean
    @GlobalClientInterceptor
    public BearerTokenAuthenticationInterceptor forwardToken() {
        Supplier<String> token = CurrentUser::token;
        return new BearerTokenAuthenticationInterceptor(token);
    }
}
