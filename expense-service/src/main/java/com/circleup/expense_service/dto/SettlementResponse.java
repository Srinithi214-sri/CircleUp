package com.circleup.expense_service.dto;

import java.math.BigDecimal;
import java.time.LocalDateTime;

import com.circleup.expense_service.enums.SettlementStatus;
import lombok.Getter;
import lombok.Setter;

@Getter
@Setter
public class SettlementResponse {
    private String settlementId;
    private String groupId;
    private String paidBy;
    private String paidTo;
    private BigDecimal amount;
    private SettlementStatus status;
    private LocalDateTime createdAt;
}
