
package com.circleup.expense_service.dto;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

import com.circleup.expense_service.enums.SplitType;
import com.circleup.expense_service.util.Money;
import com.circleup.expense_service.util.TwoDecimals;
import com.circleup.expense_service.util.Uuids;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import lombok.Getter;
import lombok.Setter;

// There is deliberately no createdBy field: the creator always comes from the caller's JWT.
@Getter
@Setter
public class ExpenseRequest {

    @NotBlank
    @Pattern(regexp = Uuids.PATTERN, message = Uuids.MESSAGE)
    private String groupId;

    @NotBlank
    private String description;

    @NotNull
    @Positive
    @TwoDecimals(integerDigits = Money.AMOUNT_INTEGER_DIGITS, message = Money.AMOUNT_MESSAGE)
    private BigDecimal amount;

    // The day the expense happened, chosen by the user
    @NotNull
    private LocalDate expenseDate;

    // Optional
    @Size(max = 500)
    private String note;

    // Optional, free text
    @Size(max = 50)
    private String category;

    @NotBlank
    @Pattern(regexp = Uuids.PATTERN, message = Uuids.MESSAGE)
    private String paidBy;

    @NotNull
    private SplitType splitType;

    @NotEmpty
    private List<@Valid ExpenseShareRequest> shares;
}
