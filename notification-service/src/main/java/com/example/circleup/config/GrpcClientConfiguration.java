package com.example.circleup.config;

import org.springframework.context.annotation.Configuration;
import org.springframework.grpc.client.ImportGrpcClients;

import com.example.circleup.grpc.GroupMembershipGrpc;

//"groups" is the name used in application.properties for group-service's address.
//
//There is no global "send the current user's token" interceptor any more. That one read the token from the
//current REST request or gRPC call, but the WebSocket side also calls group-service (IsMember), from threads
//that have no request. So each caller adds the token it has:
//  service/GroupClient                         the token of the REST request or gRPC call being handled
//  realtime/membership/GrpcGroupMembershipClient  the token the browser connected with
@Configuration
@ImportGrpcClients(target = "groups", types = GroupMembershipGrpc.GroupMembershipBlockingStub.class)
public class GrpcClientConfiguration {
}
