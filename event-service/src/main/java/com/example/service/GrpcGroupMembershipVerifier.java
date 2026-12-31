package com.example.service;

import com.example.circleup.grpc.GroupMembershipGrpc;
import com.example.circleup.grpc.IsMemberRequest;
import com.example.exception.GroupMembershipVerificationUnavailableException;
import com.example.security.CurrentUserProvider;
import io.grpc.Metadata;
import io.grpc.StatusRuntimeException;
import io.grpc.stub.MetadataUtils;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

@Component
public class GrpcGroupMembershipVerifier implements GroupMembershipVerifier {
    private static final Metadata.Key<String> AUTHORIZATION =
            Metadata.Key.of("Authorization", Metadata.ASCII_STRING_MARSHALLER);

    private final GroupMembershipGrpc.GroupMembershipBlockingStub groups;
    private final CurrentUserProvider currentUserProvider;

    @Autowired
    public GrpcGroupMembershipVerifier(GroupMembershipGrpc.GroupMembershipBlockingStub groups,
                                       CurrentUserProvider currentUserProvider) {
        this.groups = groups;
        this.currentUserProvider = currentUserProvider;
    }

    public GrpcGroupMembershipVerifier(GroupMembershipGrpc.GroupMembershipBlockingStub groups) {
        this(groups, null);
    }

    @Override
    public boolean isMember(UUID groupId, UUID userId) {
        try {
            GroupMembershipGrpc.GroupMembershipBlockingStub stub = groups.withDeadlineAfter(2, TimeUnit.SECONDS);
            if (currentUserProvider != null) {
                Metadata headers = new Metadata();
                headers.put(AUTHORIZATION, "Bearer " + currentUserProvider.currentToken());
                stub = stub.withInterceptors(MetadataUtils.newAttachHeadersInterceptor(headers));
            }
            return stub.isMember(IsMemberRequest.newBuilder()
                            .setGroupId(groupId.toString())
                            .setUserId(userId.toString())
                            .build())
                    .getMember();
        } catch (StatusRuntimeException exception) {
            throw new GroupMembershipVerificationUnavailableException(exception);
        }
    }
}
