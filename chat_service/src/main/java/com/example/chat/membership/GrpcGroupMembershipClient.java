package com.example.chat.membership;

import java.time.Duration;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.grpc.client.ImportGrpcClients;
import org.springframework.stereotype.Component;

import com.example.circleup.grpc.GetMembersReply;
import com.example.circleup.grpc.GetMembersRequest;
import com.example.circleup.grpc.GroupMembershipGrpc;
import com.example.circleup.grpc.IsMemberRequest;

import io.grpc.Metadata;
import io.grpc.StatusRuntimeException;
import io.grpc.stub.MetadataUtils;

/** Uses the Group Service contract and forwards the JWT required by its gRPC security. */
@Component
@ImportGrpcClients(target = "groups", types = GroupMembershipGrpc.GroupMembershipBlockingStub.class)
public class GrpcGroupMembershipClient implements GroupMembershipClient {

    private static final Metadata.Key<String> AUTHORIZATION =
            Metadata.Key.of("Authorization", Metadata.ASCII_STRING_MARSHALLER);

    private final GroupMembershipGrpc.GroupMembershipBlockingStub baseStub;
    private final long deadlineMillis;

    public GrpcGroupMembershipClient(GroupMembershipGrpc.GroupMembershipBlockingStub baseStub,
                                     @Value("${chat.grpc.deadline:2s}") Duration deadline) {
        this.baseStub = baseStub;
        this.deadlineMillis = deadline.toMillis();
    }

    @Override
    public boolean isMember(UUID groupId, UUID userId, String accessToken) {
        try {
            return stubWithToken(accessToken)
                    .isMember(IsMemberRequest.newBuilder()
                            .setGroupId(groupId.toString())
                            .setUserId(userId.toString())
                            .build())
                    .getMember();
        } catch (StatusRuntimeException exception) {
            throw new MembershipServiceUnavailableException(exception);
        }
    }

    @Override
    public List<GroupMemberProfile> getMembers(UUID groupId, String accessToken) {
        try {
            GetMembersReply reply = stubWithToken(accessToken)
                    .getMembers(GetMembersRequest.newBuilder()
                            .setGroupId(groupId.toString())
                            .build());
            if (!reply.getMembersList().isEmpty()) {
                return reply.getMembersList().stream()
                        .map(member -> new GroupMemberProfile(
                                UUID.fromString(member.getUserId()),
                                member.getDisplayName()))
                        .toList();
            }
            // Backward compatibility with group-service instances before MemberInfo was added.
            return reply.getUserIdsList().stream()
                    .map(id -> new GroupMemberProfile(UUID.fromString(id), ""))
                    .toList();
        } catch (StatusRuntimeException exception) {
            throw new MembershipServiceUnavailableException(exception);
        }
    }

    private GroupMembershipGrpc.GroupMembershipBlockingStub stubWithToken(String accessToken) {
        Metadata headers = new Metadata();
        headers.put(AUTHORIZATION, "Bearer " + accessToken);
        return baseStub.withDeadlineAfter(deadlineMillis, TimeUnit.MILLISECONDS)
                .withInterceptors(MetadataUtils.newAttachHeadersInterceptor(headers));
    }
}
