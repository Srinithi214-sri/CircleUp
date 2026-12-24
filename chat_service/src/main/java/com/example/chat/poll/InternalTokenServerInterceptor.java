package com.example.chat.poll;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.grpc.server.GlobalServerInterceptor;
import org.springframework.stereotype.Component;

import io.grpc.Metadata;
import io.grpc.ServerCall;
import io.grpc.ServerCallHandler;
import io.grpc.ServerInterceptor;
import io.grpc.Status;

/**
 * Protects internal service-to-service RPCs (circleup.chat.ChatPollService/*)
 * using a shared internal token header so background outbox retries can call
 * chat-service safely without a user JWT.
 */
@Component
@GlobalServerInterceptor
public class InternalTokenServerInterceptor implements ServerInterceptor {

    public static final Metadata.Key<String> INTERNAL_TOKEN_HEADER =
            Metadata.Key.of("x-internal-token", Metadata.ASCII_STRING_MARSHALLER);

    private static final String CHAT_POLL_SERVICE_PREFIX = "circleup.chat.ChatPollService/";

    private final byte[] expectedTokenBytes;

    public InternalTokenServerInterceptor(@Value("${chat.grpc.internal-token}") String expectedToken) {
        if (expectedToken == null || expectedToken.isBlank()) {
            throw new IllegalArgumentException("chat.grpc.internal-token must be configured");
        }
        this.expectedTokenBytes = expectedToken.getBytes(StandardCharsets.UTF_8);
    }

    @Override
    public <ReqT, RespT> ServerCall.Listener<ReqT> interceptCall(
            ServerCall<ReqT, RespT> call,
            Metadata headers,
            ServerCallHandler<ReqT, RespT> next) {
        String methodName = call.getMethodDescriptor().getFullMethodName();
        if (!methodName.startsWith(CHAT_POLL_SERVICE_PREFIX)) {
            return next.startCall(call, headers);
        }
        String supplied = headers.get(INTERNAL_TOKEN_HEADER);
        if (supplied == null || !MessageDigest.isEqual(
                expectedTokenBytes, supplied.getBytes(StandardCharsets.UTF_8))) {
            call.close(Status.UNAUTHENTICATED.withDescription("Missing or invalid internal gRPC token"),
                    new Metadata());
            return new ServerCall.Listener<>() { };
        }
        return next.startCall(call, headers);
    }
}
