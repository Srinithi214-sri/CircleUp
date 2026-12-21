package com.circleup.expense_service.dto;

import java.math.BigDecimal;

import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import lombok.Getter;
import lombok.Setter;

@Getter
@Setter
public class SettlementRequest {
     @NotBlank
    private String groupId;

    @NotBlank
    private String paidBy;

    @NotBlank
    private String paidTo;

    @NotNull
    @Positive
    private BigDecimal amount;

    @AssertTrue(message = "Payer and receiver must be different")
     public boolean isValidPayment() {
        return paidBy == null || paidTo == null
            || !paidBy.equals(paidTo);
}
}
