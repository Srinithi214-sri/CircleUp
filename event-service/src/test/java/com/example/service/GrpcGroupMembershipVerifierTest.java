package com.example.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.example.circleup.grpc.GetMembersReply;
import com.example.circleup.grpc.GetMembersRequest;
import com.example.circleup.grpc.GroupMembershipGrpc;
import com.example.exception.GroupMembershipVerificationUnavailableException;
import com.example.exception.GroupNotFoundException;
import io.grpc.Status;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

/**
 * Unit tests for translating group-service replies into event-service membership results.
 * The gRPC stub is mocked, so these tests do not open a network connection to group-service.
 */
@ExtendWith(MockitoExtension.class)
class GrpcGroupMembershipVerifierTest {
    @Mock GroupMembershipGrpc.GroupMembershipBlockingStub groups;

    private final UUID groupId = UUID.randomUUID();
    private final UUID userId = UUID.randomUUID();
    private GrpcGroupMembershipVerifier verifier;

    @BeforeEach
    void setUp() {
        verifier = new GrpcGroupMembershipVerifier(groups);
        // A generated blocking stub returns a new deadline-bound stub; reuse this mock for the RPC.
        when(groups.withDeadlineAfter(eq(2L), eq(TimeUnit.SECONDS))).thenReturn(groups);
    }

    @Test
    @DisplayName("returns true when GetMembers includes the authenticated user")
    void returnsTrueWhenReplyIncludesUserId() {
        when(groups.getMembers(any())).thenReturn(GetMembersReply.newBuilder()
                .addUserIds(userId.toString()).build());

        assertTrue(verifier.isMember(groupId, userId));

        ArgumentCaptor<GetMembersRequest> request = ArgumentCaptor.forClass(GetMembersRequest.class);
        verify(groups).withDeadlineAfter(2, TimeUnit.SECONDS);
        verify(groups).getMembers(request.capture());
        assertEquals(groupId.toString(), request.getValue().getGroupId());
    }

    @Test
    @DisplayName("returns false when the group exists but does not include the user")
    void returnsFalseWhenReplyDoesNotIncludeUserId() {
        when(groups.getMembers(any())).thenReturn(GetMembersReply.getDefaultInstance());

        assertFalse(verifier.isMember(groupId, userId));
    }

    @Test
    @DisplayName("maps group-service NOT_FOUND to event-service group not found")
    void throwsGroupNotFoundWhenGroupServiceReturnsNotFound() {
        when(groups.getMembers(any())).thenThrow(Status.NOT_FOUND.asRuntimeException());

        assertThrows(GroupNotFoundException.class, () -> verifier.isMember(groupId, userId));
    }

    @Test
    @DisplayName("maps gRPC UNAVAILABLE to event-service service unavailable")
    void throwsUnavailableWhenGroupServiceCannotBeReached() {
        // Simulate the status a real gRPC channel returns when group-service is stopped or unreachable.
        when(groups.getMembers(any())).thenThrow(Status.UNAVAILABLE.asRuntimeException());

        assertThrows(GroupMembershipVerificationUnavailableException.class,
                () -> verifier.isMember(groupId, userId));
    }
}
