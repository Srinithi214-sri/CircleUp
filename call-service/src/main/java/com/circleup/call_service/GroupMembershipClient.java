package com.circleup.call_service;

import java.util.List;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

import org.springframework.grpc.client.ImportGrpcClients;
import org.springframework.grpc.client.interceptor.security.BearerTokenAuthenticationInterceptor;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

import com.example.circleup.grpc.GetMembersRequest;
import com.example.circleup.grpc.GroupMembershipGrpc;
import com.example.circleup.grpc.IsMemberRequest;

import io.grpc.StatusRuntimeException;

// Asks group-service over gRPC whether someone is in a circle. If it can't answer, nobody gets in.
@Component
@ImportGrpcClients(target = "groups", types = GroupMembershipGrpc.GroupMembershipBlockingStub.class)
public class GroupMembershipClient {

    private final GroupMembershipGrpc.GroupMembershipBlockingStub groups;

    public GroupMembershipClient(GroupMembershipGrpc.GroupMembershipBlockingStub groups) {
        this.groups = groups;
    }

    public List<UUID> members(UUID groupId, String bearerToken) {
        return groups
                .withInterceptors(new BearerTokenAuthenticationInterceptor(bearerToken))
                .withDeadlineAfter(3, TimeUnit.SECONDS)
                .getMembers(GetMembersRequest.newBuilder().setGroupId(groupId.toString()).build())
                .getUserIdsList().stream().map(UUID::fromString).toList();
    }

    public boolean isMember(UUID groupId, UUID userId, String bearerToken) {
        try {
            return groups
                    .withInterceptors(new BearerTokenAuthenticationInterceptor(bearerToken))
                    .withDeadlineAfter(3, TimeUnit.SECONDS)
                    .isMember(IsMemberRequest.newBuilder()
                            .setGroupId(groupId.toString())
                            .setUserId(userId.toString())
                            .build())
                    .getMember();
        } catch (StatusRuntimeException e) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE,
                    "Can't check your circle right now. Try again in a moment.", e);
        }
    }
}
