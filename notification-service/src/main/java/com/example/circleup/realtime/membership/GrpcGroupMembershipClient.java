package com.example.circleup.realtime.membership;

import java.util.UUID;
import java.util.concurrent.TimeUnit;

import org.springframework.grpc.client.interceptor.security.BearerTokenAuthenticationInterceptor;
import org.springframework.stereotype.Component;

import com.example.circleup.grpc.GroupMembershipGrpc.GroupMembershipBlockingStub;
import com.example.circleup.grpc.IsMemberRequest;

//Calls IsMember in group-service's group.proto over gRPC
@Component
public class GrpcGroupMembershipClient implements GroupMembershipClient {

    //A SUBSCRIBE waits for this answer, so don't let a slow group-service hold it for long
    private static final long DEADLINE_SECONDS = 3;

    private final GroupMembershipBlockingStub groups;

    public GrpcGroupMembershipClient(GroupMembershipBlockingStub groups) {
        this.groups = groups;
    }

    @Override
    public boolean isMember(UUID groupId, UUID userId, String token) {
        IsMemberRequest request = IsMemberRequest.newBuilder()
                .setGroupId(groupId.toString())
                .setUserId(userId.toString())
                .build();
        //Sends "Authorization: Bearer <token>" with this one call, as group-service requires
        return groups
                .withInterceptors(new BearerTokenAuthenticationInterceptor(() -> token))
                .withDeadlineAfter(DEADLINE_SECONDS, TimeUnit.SECONDS)
                .isMember(request)
                .getMember();
    }
}
