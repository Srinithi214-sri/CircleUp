package com.example.service;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;

import com.example.circleup.grpc.GetMembersReply;
import com.example.circleup.grpc.GroupMembershipGrpc;
import com.example.exception.GroupMembershipVerificationUnavailableException;
import com.example.exception.GroupNotFoundException;
import io.grpc.Status;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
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
    void returnsTrueForMember() {
        when(groups.getMembers(any())).thenReturn(GetMembersReply.newBuilder()
                .addUserIds(userId.toString()).build());

        assertTrue(verifier.isMember(groupId, userId));
    }

    @Test
    void returnsFalseForNonMember() {
        when(groups.getMembers(any())).thenReturn(GetMembersReply.getDefaultInstance());

        assertFalse(verifier.isMember(groupId, userId));
    }

    @Test
    void mapsMissingGroupToNotFound() {
        when(groups.getMembers(any())).thenThrow(Status.NOT_FOUND.asRuntimeException());

        assertThrows(GroupNotFoundException.class, () -> verifier.isMember(groupId, userId));
    }

    @Test
    void mapsStoppedGroupServiceToUnavailable() {
        when(groups.getMembers(any())).thenThrow(Status.UNAVAILABLE.asRuntimeException());

        assertThrows(GroupMembershipVerificationUnavailableException.class,
                () -> verifier.isMember(groupId, userId));
    }
}
