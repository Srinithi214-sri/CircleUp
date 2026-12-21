// package com.circleup.expense_service.model;

// import java.math.BigDecimal;
// import java.time.LocalDateTime;

// import com.circleup.expense_service.enums.SettlementStatus;
// import lombok.Getter;
// import lombok.Setter;
// import lombok.NoArgsConstructor;

// @Getter
// @Setter
// @NoArgsConstructor
// public class Settlement {
//     private String settlementId;
//     private String groupId;
//     private String paidBy;
//     private String paidTo;
//     private BigDecimal amount;
//     private SettlementStatus status;
//     private LocalDateTime createdAt;
// }


package com.circleup.expense_service.model;

import java.math.BigDecimal;
import java.time.LocalDateTime;

import com.circleup.expense_service.enums.SettlementStatus;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

@Entity
@Table(name = "settlements")
@Getter
@Setter
@NoArgsConstructor
public class Settlement {

    @Id
    @Column(name = "settlement_id")
    private String settlementId;

    @Column(name = "group_id", nullable = false)
    private String groupId;

    @Column(name = "paid_by", nullable = false)
    private String paidBy;

    @Column(name = "paid_to", nullable = false)
    private String paidTo;

    @Column(nullable = false, precision = 12, scale = 2)
    private BigDecimal amount;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private SettlementStatus status;

    @Column(name = "created_at", nullable = false)
    private LocalDateTime createdAt;
}
