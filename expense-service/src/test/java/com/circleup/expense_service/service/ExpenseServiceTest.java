package com.circleup.expense_service.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;

import com.circleup.expense_service.dto.ExpenseRequest;
import com.circleup.expense_service.dto.ExpenseResponse;
import com.circleup.expense_service.dto.ExpenseShareRequest;
import com.circleup.expense_service.dto.ExpenseShareResponse;
import com.circleup.expense_service.enums.SplitType;
import com.circleup.expense_service.model.Expense;
import com.circleup.expense_service.model.ExpenseShare;
import com.circleup.expense_service.repository.ExpenseRepository;

@ExtendWith(MockitoExtension.class)
class ExpenseServiceTest {

    private static final String GROUP_ID = "group-1";
    private static final String EXPENSE_ID = "expense-1";

    @Mock
    private ExpenseRepository expenseRepository;

    // Real split logic, as in production.
    private final SplitCalculator splitCalculator = new SplitCalculator();

    private ExpenseService expenseService;

    @BeforeEach
    void setUp() {
        expenseService = new ExpenseService(expenseRepository, splitCalculator);
    }

    // ---------- helpers ----------

    private static BigDecimal bd(String value) {
        return new BigDecimal(value);
    }

    private static ExpenseShareRequest shareRequest(
            String userId, String amount, String percentage) {

        ExpenseShareRequest request = new ExpenseShareRequest();
        request.setUserId(userId);
        request.setAmount(amount == null ? null : bd(amount));
        request.setPercentage(percentage == null ? null : bd(percentage));
        return request;
    }

    private static ExpenseRequest request(
            String description, String amount, String paidBy,
            SplitType splitType, List<ExpenseShareRequest> shares) {

        ExpenseRequest request = new ExpenseRequest();
        request.setGroupId(GROUP_ID);
        request.setDescription(description);
        request.setAmount(bd(amount));
        request.setPaidBy(paidBy);
        request.setSplitType(splitType);
        request.setShares(shares);
        return request;
    }

    private static ExpenseRequest equalDinnerRequest() {
        return request("Dinner", "100.00", "alice", SplitType.EQUAL, List.of(
                shareRequest("alice", null, null),
                shareRequest("bob", null, null),
                shareRequest("carol", null, null)));
    }

    /** A persisted expense as the repository would return it. */
    private static Expense storedExpense(String expenseId, LocalDateTime createdAt) {
        Expense expense = new Expense();
        expense.setExpenseId(expenseId);
        expense.setGroupId(GROUP_ID);
        expense.setDescription("Taxi");
        expense.setAmount(bd("60.00"));
        expense.setPaidBy("bob");
        expense.setSplitType(SplitType.EXACT);
        expense.setCreatedAt(createdAt);

        List<ExpenseShare> shares = new ArrayList<>();
        shares.add(new ExpenseShare(1L, expense, "alice", bd("20.00"), null));
        shares.add(new ExpenseShare(2L, expense, "bob", bd("40.00"), null));
        expense.setShares(shares);

        return expense;
    }

    private Expense captureSavedExpense() {
        ArgumentCaptor<Expense> captor = ArgumentCaptor.forClass(Expense.class);
        verify(expenseRepository).save(captor.capture());
        return captor.getValue();
    }

    // ---------- create ----------

    @Nested
    class CreateExpense {

        @Test
        void createsAndSavesExpense() {
            LocalDateTime before = LocalDateTime.now();

            ExpenseResponse response = expenseService.createExpense(equalDinnerRequest());

            LocalDateTime after = LocalDateTime.now();
            Expense saved = captureSavedExpense();

            assertThat(saved.getExpenseId()).isNotBlank();
            assertThat(saved.getGroupId()).isEqualTo(GROUP_ID);
            assertThat(saved.getDescription()).isEqualTo("Dinner");
            assertThat(saved.getAmount()).isEqualByComparingTo("100.00");
            assertThat(saved.getPaidBy()).isEqualTo("alice");
            assertThat(saved.getSplitType()).isEqualTo(SplitType.EQUAL);
            assertThat(saved.getCreatedAt()).isBetween(before, after);

            assertThat(response.getExpenseId()).isEqualTo(saved.getExpenseId());
            verifyNoMoreInteractions(expenseRepository);
        }

        @Test
        void generatesValidUuidPerExpense() {
            ExpenseResponse first = expenseService.createExpense(equalDinnerRequest());
            ExpenseResponse second = expenseService.createExpense(equalDinnerRequest());

            assertThat(first.getExpenseId())
                    .matches("[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}");
            assertThat(first.getExpenseId()).isNotEqualTo(second.getExpenseId());
        }

        @Test
        void equalSplitIsCalculatedAndLinkedToParent() {
            expenseService.createExpense(equalDinnerRequest());

            Expense saved = captureSavedExpense();

            // 100.00 / 3 -> 33.33, 33.33, remainder 33.34 to last participant
            assertThat(saved.getShares())
                    .extracting(ExpenseShare::getUserId, ExpenseShare::getAmount, ExpenseShare::getPercentage)
                    .containsExactly(
                            tuple("alice", bd("33.33"), null),
                            tuple("bob", bd("33.33"), null),
                            tuple("carol", bd("33.34"), null));
            assertThat(saved.getShares()).allSatisfy(s -> assertThat(s.getExpense()).isSameAs(saved));
        }

        @Test
        void exactSplitKeepsRequestedAmounts() {
            expenseService.createExpense(request("Hotel", "250.00", "bob", SplitType.EXACT, List.of(
                    shareRequest("alice", "100.00", null),
                    shareRequest("bob", "150.00", null))));

            Expense saved = captureSavedExpense();

            assertThat(saved.getShares())
                    .extracting(ExpenseShare::getUserId, ExpenseShare::getAmount)
                    .containsExactly(
                            tuple("alice", bd("100.00")),
                            tuple("bob", bd("150.00")));
            assertThat(saved.getShares()).allSatisfy(s -> assertThat(s.getExpense()).isSameAs(saved));
        }

        @Test
        void percentageSplitCalculatesAmountsAndKeepsPercentages() {
            ExpenseResponse response = expenseService.createExpense(
                    request("Groceries", "80.00", "carol", SplitType.PERCENTAGE, List.of(
                            shareRequest("alice", null, "25"),
                            shareRequest("bob", null, "25"),
                            shareRequest("carol", null, "50"))));

            Expense saved = captureSavedExpense();

            assertThat(saved.getShares())
                    .extracting(ExpenseShare::getUserId, ExpenseShare::getAmount, ExpenseShare::getPercentage)
                    .containsExactly(
                            tuple("alice", bd("20.00"), bd("25")),
                            tuple("bob", bd("20.00"), bd("25")),
                            tuple("carol", bd("40.00"), bd("50")));

            assertThat(response.getShares())
                    .extracting(ExpenseShareResponse::getUserId,
                            ExpenseShareResponse::getAmount,
                            ExpenseShareResponse::getPercentage)
                    .containsExactly(
                            tuple("alice", bd("20.00"), bd("25")),
                            tuple("bob", bd("20.00"), bd("25")),
                            tuple("carol", bd("40.00"), bd("50")));
        }

        @Test
        void responseMirrorsSavedEntity() {
            ExpenseResponse response = expenseService.createExpense(equalDinnerRequest());

            Expense saved = captureSavedExpense();

            assertThat(response.getGroupId()).isEqualTo(saved.getGroupId());
            assertThat(response.getDescription()).isEqualTo(saved.getDescription());
            assertThat(response.getAmount()).isEqualByComparingTo(saved.getAmount());
            assertThat(response.getPaidBy()).isEqualTo(saved.getPaidBy());
            assertThat(response.getSplitType()).isEqualTo(saved.getSplitType());
            assertThat(response.getCreatedAt()).isEqualTo(saved.getCreatedAt());
            assertThat(response.getShares())
                    .extracting(ExpenseShareResponse::getUserId, ExpenseShareResponse::getAmount)
                    .containsExactly(
                            tuple("alice", bd("33.33")),
                            tuple("bob", bd("33.33")),
                            tuple("carol", bd("33.34")));
        }
    }

    // ---------- get by id ----------

    @Nested
    class GetExpenseById {

        @Test
        void returnsMappedExpense() {
            LocalDateTime createdAt = LocalDateTime.of(2026, 12, 1, 18, 30, 15);
            when(expenseRepository.findById(EXPENSE_ID))
                    .thenReturn(Optional.of(storedExpense(EXPENSE_ID, createdAt)));

            ExpenseResponse response = expenseService.getExpenseById(EXPENSE_ID);

            assertThat(response.getExpenseId()).isEqualTo(EXPENSE_ID);
            assertThat(response.getGroupId()).isEqualTo(GROUP_ID);
            assertThat(response.getDescription()).isEqualTo("Taxi");
            assertThat(response.getAmount()).isEqualByComparingTo("60.00");
            assertThat(response.getPaidBy()).isEqualTo("bob");
            assertThat(response.getSplitType()).isEqualTo(SplitType.EXACT);
            assertThat(response.getCreatedAt()).isEqualTo(createdAt);
            assertThat(response.getShares())
                    .extracting(ExpenseShareResponse::getUserId,
                            ExpenseShareResponse::getAmount,
                            ExpenseShareResponse::getPercentage)
                    .containsExactly(
                            tuple("alice", bd("20.00"), null),
                            tuple("bob", bd("40.00"), null));

            verify(expenseRepository).findById(EXPENSE_ID);
            verifyNoMoreInteractions(expenseRepository);
        }

        @Test
        void expenseWithNoSharesMapsToEmptyList() {
            Expense expense = storedExpense(EXPENSE_ID, LocalDateTime.now());
            expense.getShares().clear();
            when(expenseRepository.findById(EXPENSE_ID)).thenReturn(Optional.of(expense));

            assertThat(expenseService.getExpenseById(EXPENSE_ID).getShares()).isEmpty();
        }
    }

    // ---------- get a group's expenses ----------

    @Nested
    class GetGroupExpenses {

        @Test
        void returnsMappedPageWithPaginationMetadata() {
            Pageable pageable = PageRequest.of(1, 2, Sort.by(Sort.Direction.DESC, "createdAt"));
            Expense newer = storedExpense("expense-3", LocalDateTime.of(2026, 12, 3, 10, 0));
            Expense older = storedExpense("expense-2", LocalDateTime.of(2026, 12, 2, 10, 0));
            when(expenseRepository.findByGroupId(GROUP_ID, pageable))
                    .thenReturn(new PageImpl<>(List.of(newer, older), pageable, 5));

            Page<ExpenseResponse> page = expenseService.getGroupExpenses(GROUP_ID, pageable);

            assertThat(page.getNumber()).isEqualTo(1);
            assertThat(page.getSize()).isEqualTo(2);
            assertThat(page.getTotalElements()).isEqualTo(5);
            assertThat(page.getTotalPages()).isEqualTo(3);
            assertThat(page.getSort()).isEqualTo(pageable.getSort());
            assertThat(page.getContent())
                    .extracting(ExpenseResponse::getExpenseId, ExpenseResponse::getCreatedAt)
                    .containsExactly(
                            tuple("expense-3", LocalDateTime.of(2026, 12, 3, 10, 0)),
                            tuple("expense-2", LocalDateTime.of(2026, 12, 2, 10, 0)));
            assertThat(page.getContent())
                    .allSatisfy(r -> assertThat(r.getShares()).hasSize(2));

            verify(expenseRepository).findByGroupId(GROUP_ID, pageable);
            verifyNoMoreInteractions(expenseRepository);
        }

        @Test
        void emptyPageIsReturnedWhenNoExpenses() {
            Pageable pageable = PageRequest.of(0, 10);
            when(expenseRepository.findByGroupId(GROUP_ID, pageable)).thenReturn(Page.empty(pageable));

            Page<ExpenseResponse> page = expenseService.getGroupExpenses(GROUP_ID, pageable);

            assertThat(page.getContent()).isEmpty();
            assertThat(page.getTotalElements()).isZero();
        }
    }

    // ---------- delete a deleted group's expenses ----------

    @Test
    void deleteForGroupDeletesTheGroupsExpenses() {
        when(expenseRepository.deleteByGroupId(GROUP_ID)).thenReturn(3);

        assertThat(expenseService.deleteForGroup(GROUP_ID)).isEqualTo(3);
        verify(expenseRepository).deleteByGroupId(GROUP_ID);
    }

    // ---------- update ----------

    @Nested
    class UpdateExpense {

        @Test
        void updatesFieldsAndReplacesShares() {
            LocalDateTime createdAt = LocalDateTime.of(2026, 11, 30, 9, 0);
            Expense existing = storedExpense(EXPENSE_ID, createdAt);
            List<ExpenseShare> originalShareList = existing.getShares();
            when(expenseRepository.findById(EXPENSE_ID)).thenReturn(Optional.of(existing));

            ExpenseRequest update = request("Taxi + tip", "90.00", "carol", SplitType.PERCENTAGE, List.of(
                    shareRequest("alice", null, "50"),
                    shareRequest("carol", null, "50")));

            ExpenseResponse response = expenseService.updateExpense(EXPENSE_ID, update);

            Expense saved = captureSavedExpense();

            assertThat(saved).isSameAs(existing);
            assertThat(saved.getExpenseId()).isEqualTo(EXPENSE_ID);
            assertThat(saved.getDescription()).isEqualTo("Taxi + tip");
            assertThat(saved.getAmount()).isEqualByComparingTo("90.00");
            assertThat(saved.getPaidBy()).isEqualTo("carol");
            assertThat(saved.getSplitType()).isEqualTo(SplitType.PERCENTAGE);
            assertThat(saved.getCreatedAt()).isEqualTo(createdAt);

            // Same collection instance is reused so orphanRemoval can delete old rows.
            assertThat(saved.getShares()).isSameAs(originalShareList);
            assertThat(saved.getShares())
                    .extracting(ExpenseShare::getUserId, ExpenseShare::getAmount, ExpenseShare::getPercentage)
                    .containsExactly(
                            tuple("alice", bd("45.00"), bd("50")),
                            tuple("carol", bd("45.00"), bd("50")));
            assertThat(saved.getShares()).allSatisfy(s -> {
                assertThat(s.getExpense()).isSameAs(saved);
                assertThat(s.getId()).isNull();
            });

            assertThat(response.getExpenseId()).isEqualTo(EXPENSE_ID);
            assertThat(response.getCreatedAt()).isEqualTo(createdAt);
            assertThat(response.getShares())
                    .extracting(ExpenseShareResponse::getUserId, ExpenseShareResponse::getAmount)
                    .containsExactly(
                            tuple("alice", bd("45.00")),
                            tuple("carol", bd("45.00")));
        }

        @Test
        void findsBeforeSaving() {
            when(expenseRepository.findById(EXPENSE_ID))
                    .thenReturn(Optional.of(storedExpense(EXPENSE_ID, LocalDateTime.now())));

            expenseService.updateExpense(EXPENSE_ID, equalDinnerRequest());

            InOrder order = inOrder(expenseRepository);
            order.verify(expenseRepository).findById(EXPENSE_ID);
            order.verify(expenseRepository).save(any(Expense.class));
            verifyNoMoreInteractions(expenseRepository);
        }
    }

    // ---------- delete ----------

    @Nested
    class DeleteExpense {

        @Test
        void deletesExistingExpense() {
            when(expenseRepository.findById(EXPENSE_ID))
                    .thenReturn(Optional.of(storedExpense(EXPENSE_ID, LocalDateTime.now())));

            expenseService.deleteExpense(EXPENSE_ID);

            InOrder order = inOrder(expenseRepository);
            order.verify(expenseRepository).findById(EXPENSE_ID);
            order.verify(expenseRepository).deleteById(EXPENSE_ID);
            verify(expenseRepository, never()).save(any());
            verifyNoMoreInteractions(expenseRepository);
        }
    }
}
