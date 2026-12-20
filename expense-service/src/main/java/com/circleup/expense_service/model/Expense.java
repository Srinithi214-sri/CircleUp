package com.circleup.expense_service.model;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;
import com.circleup.expense_service.enums.SplitType;
import lombok.Getter;
import lombok.Setter;

@Getter
@Setter
public class Expense {
    private String expenseId;
    private String groupId;
    private String description;
    private BigDecimal amount;
    private String paidBy;
    private List<ExpenseShare> shares;
    private SplitType splitType;
     private LocalDateTime createdAt;

}
