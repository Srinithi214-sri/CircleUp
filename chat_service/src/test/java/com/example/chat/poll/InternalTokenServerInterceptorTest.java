package com.example.chat.poll;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import org.junit.jupiter.api.Test;

import com.example.chat.grpc.ChatPollServiceGrpc;
import com.example.chat.grpc.CreateEventPollReply;
import com.example.chat.grpc.CreateEventPollRequest;

import io.grpc.Metadata;
import io.grpc.ServerCall;
import io.grpc.ServerCallHandler;
import io.grpc.Status;

class InternalTokenServerInterceptorTest {

    @Test
    @SuppressWarnings("unchecked")
    void rejectsMissingOrWrongInternalToken() {
        InternalTokenServerInterceptor interceptor = new InternalTokenServerInterceptor("secret-token");
        ServerCall<CreateEventPollRequest, CreateEventPollReply> call = mock(ServerCall.class);
        ServerCallHandler<CreateEventPollRequest, CreateEventPollReply> next = mock(ServerCallHandler.class);
        when(call.getMethodDescriptor()).thenReturn(ChatPollServiceGrpc.getCreateEventPollMethod());

        Metadata wrong = new Metadata();
        wrong.put(InternalTokenServerInterceptor.INTERNAL_TOKEN_HEADER, "bad-token");

        interceptor.interceptCall(call, wrong, next);

        verify(next, never()).startCall(any(), any());
        verify(call).close(org.mockito.ArgumentMatchers.argThat(
                status -> status.getCode() == Status.Code.UNAUTHENTICATED), any());
    }

    @Test
    @SuppressWarnings("unchecked")
    void permitsMatchingInternalToken() {
        InternalTokenServerInterceptor interceptor = new InternalTokenServerInterceptor("secret-token");
        ServerCall<CreateEventPollRequest, CreateEventPollReply> call = mock(ServerCall.class);
        ServerCallHandler<CreateEventPollRequest, CreateEventPollReply> next = mock(ServerCallHandler.class);
        when(call.getMethodDescriptor()).thenReturn(ChatPollServiceGrpc.getCreateEventPollMethod());

        Metadata headers = new Metadata();
        headers.put(InternalTokenServerInterceptor.INTERNAL_TOKEN_HEADER, "secret-token");

        interceptor.interceptCall(call, headers, next);

        verify(next).startCall(call, headers);
        verify(call, never()).close(any(), any());
    }
}
