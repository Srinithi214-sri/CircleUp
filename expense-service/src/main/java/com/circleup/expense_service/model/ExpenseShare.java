package com.circleup.expense_service.model;

import java.math.BigDecimal;

import lombok.AllArgsConstructor;
import lombok.Getter;
import lombok.Setter;

@Getter
@Setter
@AllArgsConstructor
public class ExpenseShare {
    private String userId;
    private BigDecimal amount;
    private BigDecimal percentage;
}
