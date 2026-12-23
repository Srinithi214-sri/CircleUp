package com.example.circleup.config;

import org.springframework.context.annotation.Configuration;
import org.springframework.grpc.client.ImportGrpcClients;

import com.example.circleup.grpc.GroupMembershipGrpc;

//"groups" is the name used in application.properties for group-service's address.
//
//Unlike notification-service and event-service, there is no global interceptor that forwards
//"the current user's token": a STOMP frame is not an HTTP request, so there is no current request
//to take it from. GrpcGroupMembershipClient attaches the right user's token to each call instead.
@Configuration
@ImportGrpcClients(target = "groups", types = GroupMembershipGrpc.GroupMembershipBlockingStub.class)
public class GrpcClientConfiguration {
}
