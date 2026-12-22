package com.circleup.expense_service.dto;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

import com.circleup.expense_service.enums.SplitType;

import lombok.Getter;
import lombok.Setter;

@Getter
@Setter
public class ExpenseResponse {
    private String expenseId;
    private String groupId;
    private String description;
    private BigDecimal amount;
    private LocalDate expenseDate;
    private String note;
    private String category;
    private String paidBy;
    private SplitType splitType;
    private List<ExpenseShareResponse> shares;
    private LocalDateTime createdAt;
}
