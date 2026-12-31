package com.circleup.expense_service.dto;

import java.math.BigDecimal;

import com.circleup.expense_service.util.Money;
import com.circleup.expense_service.util.TwoDecimals;
import com.circleup.expense_service.util.Uuids;

import jakarta.validation.constraints.AssertTrue;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Positive;
import lombok.Getter;
import lombok.Setter;

@Getter
@Setter
public class SettlementRequest {
     @NotBlank
    @Pattern(regexp = Uuids.PATTERN, message = Uuids.MESSAGE)
    private String groupId;

    @NotBlank
    @Pattern(regexp = Uuids.PATTERN, message = Uuids.MESSAGE)
    private String paidBy;

    @NotBlank
    @Pattern(regexp = Uuids.PATTERN, message = Uuids.MESSAGE)
    private String paidTo;

    @NotNull
    @Positive
    @TwoDecimals(integerDigits = Money.AMOUNT_INTEGER_DIGITS, message = Money.AMOUNT_MESSAGE)
    private BigDecimal amount;

    @AssertTrue(message = "Payer and receiver must be different")
     public boolean isValidPayment() {
        return paidBy == null || paidTo == null
            || !paidBy.equals(paidTo);
}
}
