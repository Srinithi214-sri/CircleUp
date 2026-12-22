package com.example.client;

import java.util.UUID;
import java.util.concurrent.TimeUnit;

import org.springframework.stereotype.Component;

import com.example.circleup.grpc.GroupMembershipGrpc;
import com.example.circleup.grpc.IsMemberRequest;
import com.example.config.CurrentUser;
import com.example.exception.GroupServiceUnavailableException;
import com.example.exception.NotGroupMemberException;

import io.grpc.StatusRuntimeException;

// Asks group-service, over gRPC, whether the current user may use a group's events
@Component
public class GroupAccess {

    private final GroupMembershipGrpc.GroupMembershipBlockingStub groups;

    public GroupAccess(GroupMembershipGrpc.GroupMembershipBlockingStub groups) {
        this.groups = groups;
    }

    // Throws NotGroupMemberException (403) unless the current user is in the group.
    // A group that does not exist has no members, so it gives 403 too.
    public void requireMember(UUID groupId) {
        IsMemberRequest request = IsMemberRequest.newBuilder()
                .setGroupId(groupId.toString())
                .setUserId(CurrentUser.id().toString())
                .build();
        boolean member;
        try {
            // Gives up after 2 seconds, so a slow group-service cannot block us
            member = groups.withDeadlineAfter(2, TimeUnit.SECONDS).isMember(request).getMember();
        } catch (StatusRuntimeException e) {
            // Without an answer we cannot know, so we refuse rather than let anyone in (503)
            throw new GroupServiceUnavailableException(e);
        }
        if (!member) {
            throw new NotGroupMemberException(groupId);
        }
    }
}
