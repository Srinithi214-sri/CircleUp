package com.circleup.expense_service.model;

import java.math.BigDecimal;
import java.time.LocalDateTime;

import com.circleup.expense_service.enums.SettlementStatus;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

@Entity
// The unique pair is what stops a retried payment from being recorded twice, even when two copies of
// the same request arrive at the same moment. Payments without a key have a null key, and nulls never
// clash, so they are not limited.
@Table(name = "settlements", uniqueConstraints = @UniqueConstraint(
        name = "uk_settlements_group_idempotency_key", columnNames = {"group_id", "idempotency_key"}))
@Getter
@Setter
@NoArgsConstructor
public class Settlement {

    @Id
    @Column(name = "settlement_id")
    private String settlementId;

    @Column(name = "group_id", nullable = false)
    private String groupId;

    @Column(name = "paid_by", nullable = false)
    private String paidBy;

    @Column(name = "paid_to", nullable = false)
    private String paidTo;

    @Column(nullable = false, precision = 12, scale = 2)
    private BigDecimal amount;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private SettlementStatus status;

    @Column(name = "created_at", nullable = false)
    private LocalDateTime createdAt;

    // The Idempotency-Key header the payment was recorded with, if the client sent one
    @Column(name = "idempotency_key", length = 100)
    private String idempotencyKey;
}
