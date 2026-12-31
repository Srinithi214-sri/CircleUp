package com.example.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.example.circleup.grpc.GroupMembershipGrpc;
import com.example.circleup.grpc.IsMemberReply;
import com.example.circleup.grpc.IsMemberRequest;
import com.example.exception.GroupMembershipVerificationUnavailableException;
import io.grpc.Status;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class GrpcGroupMembershipVerifierTest {
    @Mock GroupMembershipGrpc.GroupMembershipBlockingStub groups;

    private final UUID groupId = UUID.randomUUID();
    private final UUID userId = UUID.randomUUID();
    private GrpcGroupMembershipVerifier verifier;

    @BeforeEach
    void setUp() {
        verifier = new GrpcGroupMembershipVerifier(groups);
        when(groups.withDeadlineAfter(eq(2L), eq(TimeUnit.SECONDS))).thenReturn(groups);
    }

    @Test
    @DisplayName("returns true when IsMember RPC returns true")
    void returnsTrueWhenIsMemberReturnsTrue() {
        when(groups.isMember(any())).thenReturn(IsMemberReply.newBuilder().setMember(true).build());

        assertTrue(verifier.isMember(groupId, userId));

        ArgumentCaptor<IsMemberRequest> request = ArgumentCaptor.forClass(IsMemberRequest.class);
        verify(groups).withDeadlineAfter(2, TimeUnit.SECONDS);
        verify(groups).isMember(request.capture());
        assertEquals(groupId.toString(), request.getValue().getGroupId());
        assertEquals(userId.toString(), request.getValue().getUserId());
    }

    @Test
    @DisplayName("returns false when IsMember returns false (non-member or missing group)")
    void returnsFalseWhenIsMemberReturnsFalse() {
        when(groups.isMember(any())).thenReturn(IsMemberReply.newBuilder().setMember(false).build());

        assertFalse(verifier.isMember(groupId, userId));
    }

    @Test
    @DisplayName("maps gRPC UNAVAILABLE to GroupMembershipVerificationUnavailableException")
    void throwsUnavailableWhenGroupServiceCannotBeReached() {
        when(groups.isMember(any())).thenThrow(Status.UNAVAILABLE.asRuntimeException());

        assertThrows(GroupMembershipVerificationUnavailableException.class,
                () -> verifier.isMember(groupId, userId));
    }
}
