package com.circleup.location_service.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.circleup.location_service.exception.AuthenticationRequiredException;
import com.circleup.location_service.exception.GroupServiceUnavailableException;
import com.circleup.location_service.exception.InvalidLocationRequestException;
import com.example.circleup.grpc.GroupMembershipGrpc;
import com.example.circleup.grpc.IsMemberReply;
import com.example.circleup.grpc.IsMemberRequest;

import io.grpc.Context;
import io.grpc.Deadline;
import io.grpc.Grpc;
import io.grpc.InsecureChannelCredentials;
import io.grpc.InsecureServerCredentials;
import io.grpc.ManagedChannel;
import io.grpc.Metadata;
import io.grpc.Server;
import io.grpc.ServerInterceptors;
import io.grpc.ServerInterceptor;
import io.grpc.Status;
import io.grpc.stub.StreamObserver;

/**
 * GroupMembershipClient against a throwaway gRPC server on a random localhost port that plays
 * group-service, so the real stub, metadata and deadline are used. No real group-service needed.
 */
class GroupMembershipClientTest {

    private static final UUID GROUP = UUID.randomUUID();
    private static final UUID USER = UUID.randomUUID();
    private static final String TOKEN = "caller-token";
    private static final Metadata.Key<String> AUTHORIZATION =
            Metadata.Key.of("Authorization", Metadata.ASCII_STRING_MARSHALLER);

    /** What the fake group-service does with the next call: answer, fail with a status, or stall. */
    private final AtomicReference<Object> behaviour = new AtomicReference<>(true);
    private final AtomicReference<String> receivedAuthorization = new AtomicReference<>();
    private final AtomicReference<IsMemberRequest> receivedRequest = new AtomicReference<>();
    private final AtomicReference<Deadline> receivedDeadline = new AtomicReference<>();

    private Server server;
    private ManagedChannel channel;
    private GroupMembershipClient client;

    @BeforeEach
    void startFakeGroupService() throws IOException {
        ServerInterceptor captureAuthorization = new ServerInterceptor() {
            @Override
            public <Q, R> io.grpc.ServerCall.Listener<Q> interceptCall(
                    io.grpc.ServerCall<Q, R> call, Metadata headers, io.grpc.ServerCallHandler<Q, R> next) {
                receivedAuthorization.set(headers.get(AUTHORIZATION));
                return next.startCall(call, headers);
            }
        };
        GroupMembershipGrpc.GroupMembershipImplBase fake = new GroupMembershipGrpc.GroupMembershipImplBase() {
            @Override
            public void isMember(IsMemberRequest request, StreamObserver<IsMemberReply> observer) {
                receivedRequest.set(request);
                receivedDeadline.set(Context.current().getDeadline());
                Object next = behaviour.get();
                if (next instanceof Status status) {
                    observer.onError(status.asRuntimeException());
                } else if ("stall".equals(next)) {
                    // never answers: the client's deadline must end the call
                } else {
                    observer.onNext(IsMemberReply.newBuilder().setMember((Boolean) next).build());
                    observer.onCompleted();
                }
            }
        };
        server = Grpc.newServerBuilderForPort(0, InsecureServerCredentials.create())
                .addService(ServerInterceptors.intercept(fake, captureAuthorization))
                .build()
                .start();
        channel = Grpc.newChannelBuilderForAddress("localhost", server.getPort(), InsecureChannelCredentials.create()).build();
        client = new GroupMembershipClient(GroupMembershipGrpc.newBlockingStub(channel));
    }

    @AfterEach
    void stop() throws InterruptedException {
        channel.shutdownNow().awaitTermination(5, TimeUnit.SECONDS);
        server.shutdownNow().awaitTermination(5, TimeUnit.SECONDS);
    }

    @Test
    void asksIsMemberWithUuidTextForwardingTheTokenWithinATwoSecondDeadline() {
        assertThat(client.isMember(GROUP, USER, TOKEN)).isTrue();

        assertThat(receivedAuthorization.get()).isEqualTo("Bearer " + TOKEN);
        assertThat(receivedRequest.get().getGroupId()).isEqualTo(GROUP.toString());
        assertThat(receivedRequest.get().getUserId()).isEqualTo(USER.toString());
        assertThat(receivedDeadline.get()).isNotNull();
        assertThat(receivedDeadline.get().timeRemaining(TimeUnit.MILLISECONDS)).isBetween(1L, 2000L);

        behaviour.set(false);
        assertThat(client.isMember(GROUP, USER, TOKEN)).isFalse();
    }

    @Test
    void mapsGroupServiceErrorsAndNeverAllowsAccessOnFailure() {
        behaviour.set(Status.UNAUTHENTICATED);
        assertThatThrownBy(() -> client.isMember(GROUP, USER, TOKEN)).isInstanceOf(AuthenticationRequiredException.class);

        behaviour.set(Status.INVALID_ARGUMENT);
        assertThatThrownBy(() -> client.isMember(GROUP, USER, TOKEN)).isInstanceOf(InvalidLocationRequestException.class);

        behaviour.set(Status.INTERNAL);
        assertThatThrownBy(() -> client.isMember(GROUP, USER, TOKEN)).isInstanceOf(GroupServiceUnavailableException.class);
    }

    @Test
    void timeoutIsUnavailable() {
        behaviour.set("stall");
        long start = System.nanoTime();

        assertThatThrownBy(() -> client.isMember(GROUP, USER, TOKEN)).isInstanceOf(GroupServiceUnavailableException.class);
        assertThat(TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start)).isBetween(1500L, 5000L);
    }

    @Test
    void unreachableGroupServiceIsUnavailable() throws InterruptedException {
        server.shutdownNow().awaitTermination(5, TimeUnit.SECONDS);

        assertThatThrownBy(() -> client.isMember(GROUP, USER, TOKEN)).isInstanceOf(GroupServiceUnavailableException.class);
    }
}
