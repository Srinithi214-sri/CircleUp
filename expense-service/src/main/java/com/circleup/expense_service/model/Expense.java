package com.circleup.expense_service.model;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;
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

    // NULL for expenses created before Flyway V3; those rows are left as they are
    @Column(name = "expense_date")
    private LocalDate expenseDate;

    @Column(length = 500)
    private String note;

    @Column(length = 50)
    private String category;

    @Column(name = "paid_by", nullable = false)
    private String paidBy;

    @OneToMany(mappedBy = "expense", cascade = CascadeType.ALL, orphanRemoval = true)
    private List<ExpenseShare> shares = new ArrayList<>();

    @Enumerated(EnumType.STRING)
    @Column(name = "split_type", nullable = false)
    private SplitType splitType;

    @Column(name = "created_at", nullable = false)
    private LocalDateTime createdAt;

    // Set from the creator's JWT, never from the request. NULL for expenses created before
    // Flyway V2; those can only be changed by the group owner.
    @Column(name = "created_by", updatable = false)
    private UUID createdBy;
}
