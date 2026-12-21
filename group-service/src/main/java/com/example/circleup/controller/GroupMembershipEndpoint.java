package com.example.circleup.controller;

import java.util.Set;
import java.util.UUID;

import org.springframework.grpc.server.service.GrpcService;

import com.example.circleup.grpc.GetMembersReply;
import com.example.circleup.grpc.GetMembersRequest;
import com.example.circleup.grpc.GroupMembershipGrpc;
import com.example.circleup.grpc.IsMemberReply;
import com.example.circleup.grpc.IsMemberRequest;
import com.example.circleup.model.Groups;
import com.example.circleup.service.GroupService;

import io.grpc.Status;
import io.grpc.stub.StreamObserver;

//Like GroupController, but for the other services: answers the gRPC calls described in group.proto.
//Spring Boot checks the caller's JWT before any of these methods run.
@GrpcService
public class GroupMembershipEndpoint extends GroupMembershipGrpc.GroupMembershipImplBase {

    private final GroupService groupService;

    public GroupMembershipEndpoint(GroupService groupService) {
        this.groupService = groupService;
    }

    //A group that does not exist has no members, so the answer is false
    @Override
    public void isMember(IsMemberRequest request, StreamObserver<IsMemberReply> observer) {
        UUID groupId = parseId("group_id", request.getGroupId());
        UUID userId = parseId("user_id", request.getUserId());

        boolean member = groupService.getGroup(groupId)
                .map(group -> group.getGroupMembers().contains(userId))
                .orElse(false);

        observer.onNext(IsMemberReply.newBuilder().setMember(member).build());
        observer.onCompleted();
    }

    @Override
    public void getMembers(GetMembersRequest request, StreamObserver<GetMembersReply> observer) {
        UUID groupId = parseId("group_id", request.getGroupId());

        Set<UUID> members = groupService.getGroup(groupId)
                .map(Groups::getGroupMembers)
                .orElseThrow(() -> Status.NOT_FOUND
                        .withDescription("Group not found: " + groupId).asRuntimeException());

        observer.onNext(GetMembersReply.newBuilder()
                .addAllUserIds(members.stream().map(UUID::toString).toList())
                .build());
        observer.onCompleted();
    }

    private static UUID parseId(String field, String value) {
        try {
            return UUID.fromString(value);
        } catch (IllegalArgumentException e) {
            throw Status.INVALID_ARGUMENT.withDescription(field + " is not a UUID").asRuntimeException();
        }
    }
}
