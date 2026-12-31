package com.circleup.expense_service.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.circleup.expense_service.dto.ExpenseResponse;
import com.circleup.expense_service.dto.ExpenseShareResponse;
import com.circleup.expense_service.dto.SettlementResponse;
import com.circleup.expense_service.group.GroupView;
import com.circleup.expense_service.security.Caller;
import com.example.circleup.grpc.ExpenseCreatedRequest;
import com.example.circleup.grpc.NotificationSenderGrpc;
import com.example.circleup.grpc.PaymentCancelledRequest;
import com.example.circleup.grpc.PaymentClaimedRequest;
import com.example.circleup.grpc.PaymentCompletedRequest;
import com.example.circleup.grpc.SendNotificationReply;

import io.grpc.ManagedChannel;
import io.grpc.ManagedChannelBuilder;
import io.grpc.Metadata;
import io.grpc.Server;
import io.grpc.ServerBuilder;
import io.grpc.ServerInterceptors;
import io.grpc.Status;
import io.grpc.stub.StreamObserver;

// Real gRPC calls to a stand-in for notification-service on a free local port
class NotificationClientTest {

    private static final UUID CREATOR = UUID.fromString("3e9c6d85-4051-4f6e-9d2c-4b5a6f7e8d9c");
    private static final String OTHER = "1c7a4b63-2e3f-4d4c-9b0a-2f3e4d5c6b7a";
    private static final Caller CALLER = new Caller(CREATOR, "token-of-creator");

    private volatile ExpenseCreatedRequest received;
    private volatile PaymentCompletedRequest receivedPayment;
    private volatile PaymentClaimedRequest receivedClaim;
    private volatile PaymentCancelledRequest receivedCancel;
    private volatile String authorization;
    private volatile Status failWith;

    private Server server;
    private ManagedChannel channel;
    private NotificationClient client;

    @BeforeEach
    void start() throws Exception {
        NotificationSenderGrpc.NotificationSenderImplBase fake = new NotificationSenderGrpc.NotificationSenderImplBase() {
            @Override
            public void expenseCreated(ExpenseCreatedRequest request, StreamObserver<SendNotificationReply> observer) {
                received = request;
                if (failWith != null) {
                    observer.onError(failWith.asRuntimeException());
                    return;
                }
                observer.onNext(SendNotificationReply.newBuilder().setNotifiedCount(1).build());
                observer.onCompleted();
            }

            @Override
            public void paymentCompleted(PaymentCompletedRequest request, StreamObserver<SendNotificationReply> observer) {
                receivedPayment = request;
                if (failWith != null) {
                    observer.onError(failWith.asRuntimeException());
                    return;
                }
                observer.onNext(SendNotificationReply.newBuilder().setNotifiedCount(2).build());
                observer.onCompleted();
            }

            @Override
            public void paymentClaimed(PaymentClaimedRequest request, StreamObserver<SendNotificationReply> observer) {
                receivedClaim = request;
                if (failWith != null) {
                    observer.onError(failWith.asRuntimeException());
                    return;
                }
                observer.onNext(SendNotificationReply.newBuilder().setNotifiedCount(1).build());
                observer.onCompleted();
            }

            @Override
            public void paymentCancelled(PaymentCancelledRequest request, StreamObserver<SendNotificationReply> observer) {
                receivedCancel = request;
                if (failWith != null) {
                    observer.onError(failWith.asRuntimeException());
                    return;
                }
                observer.onNext(SendNotificationReply.newBuilder().setNotifiedCount(1).build());
                observer.onCompleted();
            }
        };
        server = ServerBuilder.forPort(0)
                .addService(ServerInterceptors.intercept(fake, new io.grpc.ServerInterceptor() {
                    @Override
                    public <Q, R> io.grpc.ServerCall.Listener<Q> interceptCall(io.grpc.ServerCall<Q, R> call,
                            Metadata headers, io.grpc.ServerCallHandler<Q, R> next) {
                        authorization = headers.get(Metadata.Key.of("Authorization", Metadata.ASCII_STRING_MARSHALLER));
                        return next.startCall(call, headers);
                    }
                }))
                .build().start();
        channel = ManagedChannelBuilder.forAddress("localhost", server.getPort()).usePlaintext().build();
        client = new NotificationClient(NotificationSenderGrpc.newBlockingStub(channel));
    }

    @AfterEach
    void stop() {
        channel.shutdownNow();
        server.shutdownNow();
    }

    private static ExpenseResponse dinner() {
        ExpenseResponse expense = new ExpenseResponse();
        expense.setExpenseId("6f1c2d3e-4b5a-4c6d-8e7f-9a0b1c2d3e4f");
        expense.setGroupId("0b6f3a52-1d2e-4c3b-8a9f-1e2d3c4b5a69");
        expense.setDescription("Dinner");
        expense.setAmount(new BigDecimal("90.05"));
        ExpenseShareResponse mine = new ExpenseShareResponse();
        mine.setUserId(CREATOR.toString());
        ExpenseShareResponse theirs = new ExpenseShareResponse();
        theirs.setUserId(OTHER);
        expense.setShares(List.of(mine, theirs));
        return expense;
    }

    @Test
    void sendsTheExpenseAndTheCallersToken() {
        client.expenseCreated(dinner(), CALLER);

        assertThat(received.getExpenseId()).isEqualTo("6f1c2d3e-4b5a-4c6d-8e7f-9a0b1c2d3e4f");
        assertThat(received.getGroupId()).isEqualTo("0b6f3a52-1d2e-4c3b-8a9f-1e2d3c4b5a69");
        assertThat(received.getCreatorId()).isEqualTo(CREATOR.toString());
        assertThat(received.getTitle()).isEqualTo("Dinner");
        assertThat(received.getAmountCents()).isEqualTo(9005);
        assertThat(received.getParticipantIdsList()).containsExactly(CREATOR.toString(), OTHER);
        assertThat(authorization).isEqualTo("Bearer token-of-creator");
    }

    private static SettlementResponse payment() {
        SettlementResponse settlement = new SettlementResponse();
        settlement.setSettlementId("9a8b7c6d-5e4f-4a3b-9c2d-1e0f9a8b7c6d");
        settlement.setGroupId("0b6f3a52-1d2e-4c3b-8a9f-1e2d3c4b5a69");
        settlement.setPaidBy(OTHER);
        settlement.setPaidTo(CREATOR.toString());
        settlement.setAmount(new BigDecimal("46.67"));
        return settlement;
    }

    private static GroupView groupWithNames() {
        return new GroupView(UUID.fromString("0b6f3a52-1d2e-4c3b-8a9f-1e2d3c4b5a69"), CREATOR, List.of(
                new GroupView.Member(CREATOR, "OWNER", "Asha"),
                new GroupView.Member(UUID.fromString(OTHER), "MEMBER", "Ravi")));
    }

    private static Caller payer() {
        return new Caller(UUID.fromString(OTHER), "token-of-payer");
    }

    @Test
    void sendsTheClaimWithThePayersNameAndTheCallersToken() {
        client.paymentClaimed(payment(), groupWithNames(), payer());

        assertThat(receivedClaim.getSettlementId()).isEqualTo("9a8b7c6d-5e4f-4a3b-9c2d-1e0f9a8b7c6d");
        assertThat(receivedClaim.getGroupId()).isEqualTo("0b6f3a52-1d2e-4c3b-8a9f-1e2d3c4b5a69");
        assertThat(receivedClaim.getPaidBy()).isEqualTo(OTHER);
        assertThat(receivedClaim.getPaidTo()).isEqualTo(CREATOR.toString());
        assertThat(receivedClaim.getAmountCents()).isEqualTo(4667);
        assertThat(receivedClaim.getPayerName()).isEqualTo("Ravi");
        assertThat(authorization).isEqualTo("Bearer token-of-payer");
        assertThat(receivedCancel).isNull();
        assertThat(receivedPayment).isNull();
    }

    @Test
    void sendsTheCancellationWithTheReceiversNameAndTheCallersToken() {
        client.paymentCancelled(payment(), groupWithNames(), CALLER);

        assertThat(receivedCancel.getSettlementId()).isEqualTo("9a8b7c6d-5e4f-4a3b-9c2d-1e0f9a8b7c6d");
        assertThat(receivedCancel.getGroupId()).isEqualTo("0b6f3a52-1d2e-4c3b-8a9f-1e2d3c4b5a69");
        assertThat(receivedCancel.getPaidBy()).isEqualTo(OTHER);
        assertThat(receivedCancel.getPaidTo()).isEqualTo(CREATOR.toString());
        assertThat(receivedCancel.getAmountCents()).isEqualTo(4667);
        assertThat(receivedCancel.getReceiverName()).isEqualTo("Asha");
        assertThat(authorization).isEqualTo("Bearer token-of-creator");
        assertThat(receivedClaim).isNull();
        assertThat(receivedPayment).isNull();
    }

    @Test
    void sendsEmptyNamesWhenTheGroupHasNone() {
        GroupView noNames = new GroupView(UUID.fromString("0b6f3a52-1d2e-4c3b-8a9f-1e2d3c4b5a69"), CREATOR,
                List.of(new GroupView.Member(CREATOR, "OWNER")));

        client.paymentClaimed(payment(), noNames, payer());
        client.paymentCancelled(payment(), noNames, CALLER);

        assertThat(receivedClaim.getPayerName()).isEmpty();
        assertThat(receivedCancel.getReceiverName()).isEmpty();
    }

    @Test
    void paymentFailuresAreSwallowed() {
        failWith = Status.UNAVAILABLE;
        assertThatCode(() -> client.paymentClaimed(payment(), groupWithNames(), payer())).doesNotThrowAnyException();
        assertThatCode(() -> client.paymentCancelled(payment(), groupWithNames(), CALLER)).doesNotThrowAnyException();

        server.shutdownNow();
        assertThatCode(() -> client.paymentClaimed(payment(), groupWithNames(), payer())).doesNotThrowAnyException();
        assertThatCode(() -> client.paymentCancelled(payment(), groupWithNames(), CALLER)).doesNotThrowAnyException();
    }

    @Test
    void failuresAreSwallowed() {
        failWith = Status.PERMISSION_DENIED;
        assertThatCode(() -> client.expenseCreated(dinner(), CALLER)).doesNotThrowAnyException();

        server.shutdownNow();
        assertThatCode(() -> client.expenseCreated(dinner(), CALLER)).doesNotThrowAnyException();
    }
}
