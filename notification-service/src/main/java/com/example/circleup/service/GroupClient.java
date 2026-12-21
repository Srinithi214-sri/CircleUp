package com.example.circleup.service;

import java.util.Set;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;

import org.springframework.stereotype.Component;

import com.example.circleup.grpc.GetMembersRequest;
import com.example.circleup.grpc.GroupMembershipGrpc;

//Asks group-service questions over gRPC
@Component
public class GroupClient {

    private final GroupMembershipGrpc.GroupMembershipBlockingStub groups;

    public GroupClient(GroupMembershipGrpc.GroupMembershipBlockingStub groups) {
        this.groups = groups;
    }

    //Gives up after 2 seconds, so a slow group-service cannot block us.
    //Errors such as NOT_FOUND and UNAVAILABLE go on to whoever called us.
    public Set<UUID> getMembers(UUID groupId) {
        GetMembersRequest request = GetMembersRequest.newBuilder().setGroupId(groupId.toString()).build();
        return groups.withDeadlineAfter(2, TimeUnit.SECONDS)
                .getMembers(request)
                .getUserIdsList().stream()
                .map(UUID::fromString)
                .collect(Collectors.toSet());
    }
}
