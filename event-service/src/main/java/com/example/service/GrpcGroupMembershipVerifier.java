package com.example.service;

import com.example.exception.GroupMembershipVerificationUnavailableException;
import com.example.exception.GroupNotFoundException;
import com.example.circleup.grpc.GetMembersRequest;
import com.example.circleup.grpc.GroupMembershipGrpc;
import io.grpc.Status;
import io.grpc.StatusRuntimeException;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import org.springframework.stereotype.Component;

@Component
public class GrpcGroupMembershipVerifier implements GroupMembershipVerifier {
    private final GroupMembershipGrpc.GroupMembershipBlockingStub groups;

    public GrpcGroupMembershipVerifier(GroupMembershipGrpc.GroupMembershipBlockingStub groups) {
        this.groups = groups;
    }

    @Override
    public boolean isMember(UUID groupId, UUID userId) {
        try {
            var reply = groups.withDeadlineAfter(2, TimeUnit.SECONDS)
                    .getMembers(GetMembersRequest.newBuilder().setGroupId(groupId.toString()).build());
            return reply.getUserIdsList().stream().anyMatch(userId.toString()::equals);
        } catch (StatusRuntimeException exception) {
            if (exception.getStatus().getCode() == Status.Code.NOT_FOUND) {
                throw new GroupNotFoundException(groupId);
            }
            throw new GroupMembershipVerificationUnavailableException(exception);
        }
    }
}
