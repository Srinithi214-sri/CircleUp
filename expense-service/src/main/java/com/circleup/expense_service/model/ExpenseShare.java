// package com.circleup.expense_service.model;

// import java.math.BigDecimal;

// import lombok.AllArgsConstructor;
// import lombok.Getter;
// import lombok.Setter;

// @Getter
// @Setter
// @AllArgsConstructor
// public class ExpenseShare {
//     private String userId;
//     private BigDecimal amount;
//     private BigDecimal percentage;
// }


package com.circleup.expense_service.model;

import java.math.BigDecimal;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.Setter;
import lombok.NoArgsConstructor;
import lombok.AllArgsConstructor;

@Entity
@Table(name = "expense_shares")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
public class ExpenseShare {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "expense_id", nullable = false)
    private Expense expense;

    @Column(name = "user_id", nullable = false)
    private String userId;

    @Column(nullable = false, precision = 12, scale = 2)
    private BigDecimal amount;

    @Column(precision = 5, scale = 2)
    private BigDecimal percentage;
}
