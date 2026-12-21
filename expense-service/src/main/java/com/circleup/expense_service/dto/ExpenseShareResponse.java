
package com.circleup.expense_service.dto;

import java.math.BigDecimal;

import lombok.Getter;
import lombok.Setter;

@Getter
@Setter
public class ExpenseShareResponse {

    private String userId;
    private BigDecimal amount;
    private BigDecimal percentage;
}
