package com.circleup.expense_service.model;

import java.math.BigDecimal;
import java.time.LocalDateTime;

import com.circleup.expense_service.enums.SettlementStatus;
import lombok.Getter;
import lombok.Setter;
import lombok.NoArgsConstructor;

@Getter
@Setter
@NoArgsConstructor
public class Settlement {
    private String settlementId;
    private String groupId;
    private String paidBy;
    private String paidTo;
    private BigDecimal amount;
    private SettlementStatus status;
    private LocalDateTime createdAt;
}