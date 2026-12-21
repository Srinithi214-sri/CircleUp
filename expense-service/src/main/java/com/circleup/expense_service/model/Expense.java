// package com.circleup.expense_service.model;

// import java.math.BigDecimal;
// import java.time.LocalDateTime;
// import java.util.List;
// import com.circleup.expense_service.enums.SplitType;
// import lombok.Getter;
// import lombok.Setter;

// @Getter
// @Setter
// public class Expense {
//     private String expenseId;
//     private String groupId;
//     private String description;
//     private BigDecimal amount;
//     private String paidBy;
//     private List<ExpenseShare> shares;
//     private SplitType splitType;
//      private LocalDateTime createdAt;

// }


package com.circleup.expense_service.model;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;
import java.util.ArrayList;
import com.circleup.expense_service.enums.SplitType;
import jakarta.persistence.*;
import lombok.Getter;
import lombok.Setter;

@Entity
@Table(name = "expenses")
@Getter
@Setter
public class Expense {

    @Id
    @Column(name = "expense_id")
    private String expenseId;

    @Column(name = "group_id", nullable = false)
    private String groupId;

    private String description;

    @Column(nullable = false, precision = 12, scale = 2)
    private BigDecimal amount;

    @Column(name = "paid_by", nullable = false)
    private String paidBy;

    @OneToMany(mappedBy = "expense", cascade = CascadeType.ALL, orphanRemoval = true)
    private List<ExpenseShare> shares = new ArrayList<>();

    @Enumerated(EnumType.STRING)
    @Column(name = "split_type", nullable = false)
    private SplitType splitType;

    @Column(name = "created_at", nullable = false)
    private LocalDateTime createdAt;
}
