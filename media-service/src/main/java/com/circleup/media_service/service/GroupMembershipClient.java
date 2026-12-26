package com.circleup.media_service.service;

import java.util.List;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

import org.springframework.grpc.client.ImportGrpcClients;
import org.springframework.grpc.client.interceptor.security.BearerTokenAuthenticationInterceptor;
import org.springframework.stereotype.Component;

import com.circleup.media_service.exception.GroupNotFoundException;
import com.circleup.media_service.exception.GroupServiceUnavailableException;
import com.example.circleup.grpc.GetMembersRequest;
import com.example.circleup.grpc.GroupMembershipGrpc;
import com.example.circleup.grpc.IsMemberRequest;

import io.grpc.Status;
import io.grpc.StatusRuntimeException;

/**
 * Asks group-service about group members over gRPC (src/main/proto/group.proto).
 * "groups" is the channel name in application.properties that holds group-service's address.
 *
 * <p>Every call carries the caller's own JWT, because group-service checks it. Results are never
 * cached. Failures fail closed: a missing group is {@link GroupNotFoundException}; anything else
 * (connection refused, deadline exceeded, rejected token, unexpected reply) is
 * {@link GroupServiceUnavailableException}, never a "not a member" answer.
 *
 * <p>Do not call this from inside a database transaction: a slow group-service would keep the
 * transaction and its connection open.
 */
@Component
@ImportGrpcClients(target = "groups", types = GroupMembershipGrpc.GroupMembershipBlockingStub.class)
public class GroupMembershipClient {

    private static final long DEADLINE_SECONDS = 2;

    private final GroupMembershipGrpc.GroupMembershipBlockingStub groups;

    public GroupMembershipClient(GroupMembershipGrpc.GroupMembershipBlockingStub groups) {
        this.groups = groups;
    }

    /**
     * IsMember. group-service answers false for a group that does not exist.
     *
     * @param bearerToken the caller's JWT, without the "Bearer " prefix
     * @throws GroupServiceUnavailableException group-service could not give an answer
     */
    public boolean isMember(UUID groupId, UUID userId, String bearerToken) {
        IsMemberRequest request = IsMemberRequest.newBuilder()
                .setGroupId(groupId.toString())
                .setUserId(userId.toString())
                .build();
        try {
            return stub(bearerToken).isMember(request).getMember();
        } catch (StatusRuntimeException e) {
            throw new GroupServiceUnavailableException("IsMember", e);
        }
    }

    /**
     * GetMembers.
     *
     * @param bearerToken the caller's JWT, without the "Bearer " prefix
     * @return the user IDs of the group's members
     * @throws GroupNotFoundException           the group does not exist
     * @throws GroupServiceUnavailableException group-service could not give a usable answer
     */
    public List<UUID> getMembers(UUID groupId, String bearerToken) {
        GetMembersRequest request = GetMembersRequest.newBuilder()
                .setGroupId(groupId.toString())
                .build();
        List<String> userIds;
        try {
            userIds = stub(bearerToken).getMembers(request).getUserIdsList();
        } catch (StatusRuntimeException e) {
            if (e.getStatus().getCode() == Status.Code.NOT_FOUND) {
                throw new GroupNotFoundException(groupId);
            }
            throw new GroupServiceUnavailableException("GetMembers", e);
        }
        try {
            return userIds.stream().map(UUID::fromString).toList();
        } catch (IllegalArgumentException e) {
            throw new GroupServiceUnavailableException("GetMembers returned an invalid user ID", e);
        }
    }

    // A new deadline per call: a deadline set once on the shared stub would expire for all later calls
    private GroupMembershipGrpc.GroupMembershipBlockingStub stub(String bearerToken) {
        if (bearerToken == null || bearerToken.isBlank()) {
            throw new IllegalArgumentException("A bearer token is required to call group-service");
        }
        return groups
                .withInterceptors(new BearerTokenAuthenticationInterceptor(bearerToken))
                .withDeadlineAfter(DEADLINE_SECONDS, TimeUnit.SECONDS);
    }
}
