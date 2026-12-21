package com.example.circleup;

import java.io.IOException;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

import com.example.circleup.grpc.GetMembersReply;
import com.example.circleup.grpc.GetMembersRequest;
import com.example.circleup.grpc.GroupMembershipGrpc;

import io.grpc.Metadata;
import io.grpc.Server;
import io.grpc.ServerBuilder;
import io.grpc.ServerCall;
import io.grpc.ServerCallHandler;
import io.grpc.ServerInterceptor;
import io.grpc.Status;
import io.grpc.stub.StreamObserver;

//Stands in for group-service on a real port, so the tests make real gRPC calls without it
class FakeGroupService extends GroupMembershipGrpc.GroupMembershipImplBase implements ServerInterceptor {

	final Map<String, List<UUID>> groups = new ConcurrentHashMap<>();
	volatile String lastAuthorization;
	volatile boolean hangs;

	private final Server server;

	FakeGroupService() {
		try {
			server = ServerBuilder.forPort(0).addService(this).intercept(this).build().start();
		} catch (IOException e) {
			throw new IllegalStateException(e);
		}
	}

	int port() {
		return server.getPort();
	}

	@Override
	public void getMembers(GetMembersRequest request, StreamObserver<GetMembersReply> observer) {
		if (hangs) {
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

	@Override
	public <Q, R> ServerCall.Listener<Q> interceptCall(ServerCall<Q, R> call, Metadata headers,
			ServerCallHandler<Q, R> next) {
		lastAuthorization = headers.get(Metadata.Key.of("Authorization", Metadata.ASCII_STRING_MARSHALLER));
		return next.startCall(call, headers);
	}
}
