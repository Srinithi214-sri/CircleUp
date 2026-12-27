package com.circleup.location_service.service;

import java.util.UUID;
import java.util.concurrent.TimeUnit;

import org.springframework.grpc.client.ImportGrpcClients;
import org.springframework.grpc.client.interceptor.security.BearerTokenAuthenticationInterceptor;
import org.springframework.stereotype.Component;

import com.circleup.location_service.exception.AuthenticationRequiredException;
import com.circleup.location_service.exception.GroupServiceUnavailableException;
import com.circleup.location_service.exception.InvalidLocationRequestException;
import com.example.circleup.grpc.GroupMembershipGrpc;
import com.example.circleup.grpc.IsMemberRequest;

import io.grpc.StatusRuntimeException;

/**
 * Asks group-service over gRPC (src/main/proto/group.proto, unchanged copy) whether a user is in a
 * group. "groups" is the channel name in application.properties. Every call carries the caller's own
 * JWT as "Authorization: Bearer ...", because group-service checks it. Results are never cached.
 *
 * <p>Fails closed: an error is never turned into "is a member".
 */
@Component
@ImportGrpcClients(target = "groups", types = GroupMembershipGrpc.GroupMembershipBlockingStub.class)
public class GroupMembershipClient {

    static final long DEADLINE_SECONDS = 2;

    private final GroupMembershipGrpc.GroupMembershipBlockingStub groups;

    public GroupMembershipClient(GroupMembershipGrpc.GroupMembershipBlockingStub groups) {
        this.groups = groups;
    }

    /**
     * IsMember. group-service answers false for a group that does not exist.
     *
     * @throws AuthenticationRequiredException  group-service rejected the token (UNAUTHENTICATED)
     * @throws InvalidLocationRequestException  group-service rejected an ID (INVALID_ARGUMENT)
     * @throws GroupServiceUnavailableException unreachable, deadline exceeded or any other failure
     */
    public boolean isMember(UUID groupId, UUID userId, String bearerToken) {
        IsMemberRequest request = IsMemberRequest.newBuilder()
                .setGroupId(groupId.toString())
                .setUserId(userId.toString())
                .build();
        try {
            // A new deadline per call: one set on the shared stub would expire for all later calls
            return groups
                    .withInterceptors(new BearerTokenAuthenticationInterceptor(bearerToken))
                    .withDeadlineAfter(DEADLINE_SECONDS, TimeUnit.SECONDS)
                    .isMember(request)
                    .getMember();
        } catch (StatusRuntimeException e) {
            switch (e.getStatus().getCode()) {
                case UNAUTHENTICATED -> throw new AuthenticationRequiredException("Group Service rejected the token");
                case INVALID_ARGUMENT -> throw new InvalidLocationRequestException("Invalid group or user ID");
                default -> throw new GroupServiceUnavailableException(e);
            }
        }
    }
}
