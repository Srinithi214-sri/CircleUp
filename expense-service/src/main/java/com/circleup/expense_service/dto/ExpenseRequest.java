
package com.circleup.expense_service.dto;

import java.math.BigDecimal;
import java.util.List;

import com.circleup.expense_service.enums.SplitType;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import lombok.Getter;
import lombok.Setter;

@Getter
@Setter
public class ExpenseRequest {

    @NotBlank
    private String groupId;

    @NotBlank
    private String description;

    @NotNull
    @Positive
    private BigDecimal amount;

    @NotBlank
    private String paidBy;

    @NotNull
    private SplitType splitType;

    @NotEmpty
    private List<@Valid ExpenseShareRequest> shares;
}
