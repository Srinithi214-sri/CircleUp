package com.example;

import java.io.IOException;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;

import com.example.circleup.grpc.GroupMembershipGrpc;
import com.example.circleup.grpc.IsMemberReply;
import com.example.circleup.grpc.IsMemberRequest;
import com.example.circleup.grpc.NotificationSenderGrpc;
import com.example.circleup.grpc.SendNotificationReply;
import com.example.circleup.grpc.SendNotificationRequest;

import io.grpc.Metadata;
import io.grpc.Server;
import io.grpc.ServerBuilder;
import io.grpc.ServerCall;
import io.grpc.ServerCallHandler;
import io.grpc.ServerInterceptor;
import io.grpc.Status;
import io.grpc.stub.StreamObserver;

// Stands in for group-service and notification-service on a real port,
// so the tests make real gRPC calls without either of them running
class FakeServices implements ServerInterceptor {

    // group id -> its members
    final Map<String, Set<UUID>> groups = new ConcurrentHashMap<>();
    final List<SendNotificationRequest> sentNotifications = new CopyOnWriteArrayList<>();
    volatile String lastAuthorization;
    volatile boolean groupServiceDown;
    volatile boolean notificationServiceDown;

    private final Server server;

    FakeServices() {
        try {
            server = ServerBuilder.forPort(0)
                    .addService(new Groups())
                    .addService(new Notifications())
                    .intercept(this)
                    .build()
                    .start();
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    int port() {
        return server.getPort();
    }

    void reset() {
        groups.clear();
        sentNotifications.clear();
        lastAuthorization = null;
        groupServiceDown = false;
        notificationServiceDown = false;
    }

    private class Groups extends GroupMembershipGrpc.GroupMembershipImplBase {
        @Override
        public void isMember(IsMemberRequest request, StreamObserver<IsMemberReply> observer) {
            if (groupServiceDown) {
                observer.onError(Status.UNAVAILABLE.asRuntimeException());
                return;
            }
            boolean member = groups.getOrDefault(request.getGroupId(), Set.of())
                    .contains(UUID.fromString(request.getUserId()));
            observer.onNext(IsMemberReply.newBuilder().setMember(member).build());
            observer.onCompleted();
        }
    }

    private class Notifications extends NotificationSenderGrpc.NotificationSenderImplBase {
        @Override
        public void sendNotification(SendNotificationRequest request, StreamObserver<SendNotificationReply> observer) {
            if (notificationServiceDown) {
                observer.onError(Status.UNAVAILABLE.asRuntimeException());
                return;
            }
            sentNotifications.add(request);
            observer.onNext(SendNotificationReply.newBuilder().setNotifiedCount(1).build());
            observer.onCompleted();
        }
    }

    @Override
    public <Q, R> ServerCall.Listener<Q> interceptCall(ServerCall<Q, R> call, Metadata headers,
            ServerCallHandler<Q, R> next) {
        lastAuthorization = headers.get(Metadata.Key.of("Authorization", Metadata.ASCII_STRING_MARSHALLER));
        return next.startCall(call, headers);
    }
}
