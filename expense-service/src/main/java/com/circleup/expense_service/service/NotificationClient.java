package com.circleup.expense_service.service;

import java.util.concurrent.TimeUnit;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.grpc.client.ImportGrpcClients;
import org.springframework.grpc.client.interceptor.security.BearerTokenAuthenticationInterceptor;
import org.springframework.stereotype.Component;

import com.circleup.expense_service.dto.ExpenseResponse;
import com.circleup.expense_service.dto.ExpenseShareResponse;
import com.circleup.expense_service.dto.SettlementResponse;
import com.circleup.expense_service.group.GroupView;
import com.circleup.expense_service.security.Caller;
import com.example.circleup.grpc.ExpenseCreatedRequest;
import com.example.circleup.grpc.NotificationSenderGrpc;
import com.example.circleup.grpc.PaymentCancelledRequest;
import com.example.circleup.grpc.PaymentClaimedRequest;

// Tells notification-service over gRPC about a new expense, a payment the payer marked as paid,
// or a claimed payment the receiver did not confirm. Settling a payment sends nothing.
// "notifications" is the name used in application.properties for its address.
@Component
@ImportGrpcClients(target = "notifications", types = NotificationSenderGrpc.NotificationSenderBlockingStub.class)
public class NotificationClient {

    private static final Logger log = LoggerFactory.getLogger(NotificationClient.class);

    private final NotificationSenderGrpc.NotificationSenderBlockingStub notifications;

    public NotificationClient(NotificationSenderGrpc.NotificationSenderBlockingStub notifications) {
        this.notifications = notifications;
    }

    // Call only after the expense is saved. Never throws: the expense exists whatever happens here.
    // The caller's token is sent along, as with group-service; notification-service checks it.
    public void expenseCreated(ExpenseResponse expense, Caller caller) {
        try {
            ExpenseCreatedRequest request = ExpenseCreatedRequest.newBuilder()
                    .setExpenseId(expense.getExpenseId())
                    .setGroupId(expense.getGroupId())
                    .setCreatorId(caller.userId().toString())
                    .setTitle(expense.getDescription())
                    .setAmountCents(expense.getAmount().movePointRight(2).longValueExact())
                    .addAllParticipantIds(expense.getShares().stream().map(ExpenseShareResponse::getUserId).toList())
                    .build();
            notifications.withInterceptors(new BearerTokenAuthenticationInterceptor(caller.token()))
                    .withDeadlineAfter(2, TimeUnit.SECONDS)
                    .expenseCreated(request);
        } catch (RuntimeException e) {
            log.warn("ExpenseCreated notification failed for expense {}: {}", expense.getExpenseId(), e.toString());
        }
    }

    // Call only after the payer moved the payment from PENDING to CLAIMED; the caller is the payer.
    // Only the receiver is notified ("Arun says they paid you 250"). Never throws, like expenseCreated.
    // The names come from group-service and are only used in the notification text.
    public void paymentClaimed(SettlementResponse settlement, GroupView group, Caller caller) {
        try {
            PaymentClaimedRequest request = PaymentClaimedRequest.newBuilder()
                    .setSettlementId(settlement.getSettlementId())
                    .setGroupId(settlement.getGroupId())
                    .setPaidBy(settlement.getPaidBy())
                    .setPaidTo(settlement.getPaidTo())
                    .setAmountCents(amountCents(settlement))
                    .setPayerName(group.nameOf(settlement.getPaidBy()))
                    .build();
            notifications.withInterceptors(new BearerTokenAuthenticationInterceptor(caller.token()))
                    .withDeadlineAfter(2, TimeUnit.SECONDS)
                    .paymentClaimed(request);
        } catch (RuntimeException e) {
            log.warn("PaymentClaimed notification failed for settlement {}: {}",
                    settlement.getSettlementId(), e.toString());
        }
    }

    // Call only after the receiver moved the payment from CLAIMED to CANCELLED; the caller is the
    // receiver. Only the payer is notified that the payment was not confirmed. Never throws.
    public void paymentCancelled(SettlementResponse settlement, GroupView group, Caller caller) {
        try {
            PaymentCancelledRequest request = PaymentCancelledRequest.newBuilder()
                    .setSettlementId(settlement.getSettlementId())
                    .setGroupId(settlement.getGroupId())
                    .setPaidBy(settlement.getPaidBy())
                    .setPaidTo(settlement.getPaidTo())
                    .setAmountCents(amountCents(settlement))
                    .setReceiverName(group.nameOf(settlement.getPaidTo()))
                    .build();
            notifications.withInterceptors(new BearerTokenAuthenticationInterceptor(caller.token()))
                    .withDeadlineAfter(2, TimeUnit.SECONDS)
                    .paymentCancelled(request);
        } catch (RuntimeException e) {
            log.warn("PaymentCancelled notification failed for settlement {}: {}",
                    settlement.getSettlementId(), e.toString());
        }
    }

    // Amounts have at most 2 decimals (validated on the way in), so 250.00 is exactly 25000
    private static long amountCents(SettlementResponse settlement) {
        return settlement.getAmount().movePointRight(2).longValueExact();
    }
}
