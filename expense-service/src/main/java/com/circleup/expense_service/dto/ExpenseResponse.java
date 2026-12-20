package com.circleup.expense_service.dto;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;

import com.circleup.expense_service.enums.SplitType;
import com.circleup.expense_service.model.ExpenseShare;
import lombok.Getter;
import lombok.Setter;

@Getter
@Setter
public class ExpenseResponse {
    private String expenseId;
    private String groupId;
    private String description;
    private BigDecimal amount;
    private String paidBy;
    private SplitType splitType;
    private List<ExpenseShare> shares;
    private LocalDateTime createdAt;
}
