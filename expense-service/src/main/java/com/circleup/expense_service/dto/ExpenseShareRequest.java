
package com.circleup.expense_service.dto;

import java.math.BigDecimal;

import com.circleup.expense_service.util.Money;
import com.circleup.expense_service.util.TwoDecimals;
import com.circleup.expense_service.util.Uuids;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.PositiveOrZero;
import lombok.Getter;
import lombok.Setter;

@Getter
@Setter
public class ExpenseShareRequest {

    @NotBlank
    @Pattern(regexp = Uuids.PATTERN, message = Uuids.MESSAGE)
    private String userId;

    @PositiveOrZero
    @TwoDecimals(integerDigits = Money.AMOUNT_INTEGER_DIGITS, message = Money.AMOUNT_MESSAGE)
    private BigDecimal amount;

    @PositiveOrZero
    @TwoDecimals(integerDigits = Money.PERCENTAGE_INTEGER_DIGITS, message = Money.PERCENTAGE_MESSAGE)
    private BigDecimal percentage;
}
