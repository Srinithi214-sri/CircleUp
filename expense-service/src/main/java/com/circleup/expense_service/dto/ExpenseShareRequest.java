
package com.circleup.expense_service.dto;

import java.math.BigDecimal;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.PositiveOrZero;
import lombok.Getter;
import lombok.Setter;

@Getter
@Setter
public class ExpenseShareRequest {

    @NotBlank
    private String userId;

    @PositiveOrZero
    private BigDecimal amount;

    @PositiveOrZero
    private BigDecimal percentage;
}
