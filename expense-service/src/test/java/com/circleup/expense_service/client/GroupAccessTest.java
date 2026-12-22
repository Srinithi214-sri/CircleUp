package com.circleup.expense_service.client;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;

import com.circleup.expense_service.exception.GroupServiceUnavailableException;
import com.circleup.expense_service.exception.NotGroupMemberException;
import com.example.circleup.grpc.GetMembersReply;
import com.example.circleup.grpc.GetMembersRequest;
import com.example.circleup.grpc.GroupMembershipGrpc;

import io.grpc.ManagedChannel;
import io.grpc.ManagedChannelBuilder;
import io.grpc.Server;
import io.grpc.ServerBuilder;
import io.grpc.Status;
import io.grpc.stub.StreamObserver;

// The real membership checks, over real gRPC calls to a fake group-service
class GroupAccessTest {

    private static final FakeGroupService FAKE = new FakeGroupService();
    private static Server server;
    private static ManagedChannel channel;

    private final UUID me = UUID.randomUUID();
    private final UUID friend = UUID.randomUUID();
    private final String group = UUID.randomUUID().toString();

    private GroupAccess groupAccess;

    @BeforeAll
    static void startFakeGroupService() throws IOException {
        server = ServerBuilder.forPort(0).addService(FAKE).build().start();
        channel = ManagedChannelBuilder.forAddress("localhost", server.getPort()).usePlaintext().build();
    }

    @AfterAll
    static void stopFakeGroupService() {
        channel.shutdownNow();
        server.shutdownNow();
    }

    @BeforeEach
    void setUp() {
        FAKE.groups.clear();
        FAKE.down = false;
        FAKE.calls.set(0);
        FAKE.groups.put(group, List.of(me, friend));
        groupAccess = new GroupAccess(GroupMembershipGrpc.newBlockingStub(channel));
        // As if a request with my token had come in
        Jwt jwt = Jwt.withTokenValue("token").header("alg", "RS256").claim("userId", me.toString()).build();
        SecurityContextHolder.getContext().setAuthentication(new JwtAuthenticationToken(jwt));
    }

    @AfterEach
    void clearContext() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void membersAreLetIn() {
        assertThatCode(() -> groupAccess.requireMember(group)).doesNotThrowAnyException();
    }

    @Test
    void nonMembersAreRefused() {
        FAKE.groups.put(group, List.of(friend));

        assertThatThrownBy(() -> groupAccess.requireMember(group)).isInstanceOf(NotGroupMemberException.class);
    }

    @Test
    void aGroupThatDoesNotExistIsRefusedLikeAnyOther() {
        String unknown = UUID.randomUUID().toString();

        assertThatThrownBy(() -> groupAccess.requireMember(unknown)).isInstanceOf(NotGroupMemberException.class);
    }

    @Test
    void refusesWhenGroupServiceDoesNotAnswer() {
        FAKE.down = true;

        assertThatThrownBy(() -> groupAccess.requireMember(group))
                .isInstanceOf(GroupServiceUnavailableException.class);
    }

    @Test
    void groupIdsMustBeLowercaseUuidsAndGroupServiceIsNotAskedOtherwise() {
        for (String bad : List.of("group-1", "", group.toUpperCase())) {
            assertThatThrownBy(() -> groupAccess.requireMember(bad)).isInstanceOf(IllegalArgumentException.class);
        }
        assertThat(FAKE.calls.get()).isZero();
    }

    @Test
    void everyoneInvolvedMustBeInTheGroup() {
        assertThatCode(() -> groupAccess.requireMembers(group, List.of(me.toString(), friend.toString())))
                .doesNotThrowAnyException();

        String stranger = UUID.randomUUID().toString();
        assertThatThrownBy(() -> groupAccess.requireMembers(group, List.of(me.toString(), stranger)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining(stranger);
        // The same person written in capitals would be stored as a different person
        assertThatThrownBy(() -> groupAccess.requireMembers(group, List.of(friend.toString().toUpperCase())))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> groupAccess.requireMembers(group, List.of("bob")))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void blankParticipantsAreLeftForTheServicesToReject() {
        assertThatCode(() -> groupAccess.requireMembers(group, Arrays.asList(null, "", friend.toString())))
                .doesNotThrowAnyException();
    }

    @Test
    void theCurrentUserIsCheckedEvenWhenEveryoneElseIsAMember() {
        FAKE.groups.put(group, List.of(friend));

        assertThatThrownBy(() -> groupAccess.requireMembers(group, List.of(friend.toString())))
                .isInstanceOf(NotGroupMemberException.class);
    }

    private static class FakeGroupService extends GroupMembershipGrpc.GroupMembershipImplBase {
        final Map<String, List<UUID>> groups = new ConcurrentHashMap<>();
        final AtomicInteger calls = new AtomicInteger();
        volatile boolean down;

        @Override
        public void getMembers(GetMembersRequest request, StreamObserver<GetMembersReply> observer) {
            calls.incrementAndGet();
            if (down) {
                observer.onError(Status.UNAVAILABLE.asRuntimeException());
                return;
            }
            List<UUID> members = groups.get(request.getGroupId());
            if (members == null) {
                observer.onError(Status.NOT_FOUND.asRuntimeException());
                return;
            }
            observer.onNext(GetMembersReply.newBuilder()
                    .addAllUserIds(members.stream().map(UUID::toString).toList()).build());
            observer.onCompleted();
        }
    }
}
