package com.circleup.expense_service.dto;

import java.math.BigDecimal;
import lombok.Getter;
import lombok.Setter;

@Getter
@Setter
public class DebtResponse {
    private String groupId;
    private String debtorId;
    private String creditorId;
    private BigDecimal amount;

}
