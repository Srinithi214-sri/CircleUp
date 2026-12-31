package com.circleup.expense_service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import javax.sql.DataSource;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIf;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import com.circleup.expense_service.dto.BalanceResponse;
import com.circleup.expense_service.dto.DebtResponse;
import com.circleup.expense_service.dto.ExpenseRequest;
import com.circleup.expense_service.dto.ExpenseResponse;
import com.circleup.expense_service.dto.ExpenseShareRequest;
import com.circleup.expense_service.dto.SettlementRequest;
import com.circleup.expense_service.dto.SettlementResponse;
import com.circleup.expense_service.enums.SettlementStatus;
import com.circleup.expense_service.enums.SplitType;
import com.circleup.expense_service.exception.ExpenseNotFoundException;
import com.circleup.expense_service.exception.OperationNotPermittedException;
import com.circleup.expense_service.exception.SettlementNotFoundException;
import com.circleup.expense_service.exception.SettlementStateConflictException;
import com.circleup.expense_service.group.GroupClient;
import com.circleup.expense_service.group.GroupView;
import com.circleup.expense_service.model.Expense;
import com.circleup.expense_service.model.ExpenseShare;
import com.circleup.expense_service.model.Settlement;
import com.circleup.expense_service.repository.ExpenseRepository;
import com.circleup.expense_service.repository.SettlementRepository;
import com.circleup.expense_service.security.Caller;
import com.circleup.expense_service.security.TestJwt;
import com.circleup.expense_service.service.ExpenseAccessService;
import com.circleup.expense_service.service.ExpenseService;
import com.circleup.expense_service.service.NotificationClient;
import com.circleup.expense_service.service.RecordedSettlement;
import com.circleup.expense_service.service.SettlementAccessService;

/**
 * Real PostgreSQL (disposable container) with Flyway V1 + V2 + V3, real services and repositories;
 * only group-service is replaced by a mock. Skipped when Docker is not available. Never uses
 * the shared expenses_db.
 */
@SpringBootTest
@Import(TestcontainersConfiguration.class)
@EnabledIf(value = "com.circleup.expense_service.TestcontainersConfiguration#dockerAvailable",
        disabledReason = "Needs Docker for a disposable PostgreSQL; never uses the shared database")
class PersistenceIntegrationTest {

    private static final UUID GROUP_A = UUID.fromString("0b6f3a52-1d2e-4c3b-8a9f-1e2d3c4b5a69");
    private static final UUID GROUP_B = UUID.fromString("5abe8fa7-6273-4b80-9f4e-6d7c8b9a0f1e");
    private static final UUID GROUP_C = UUID.fromString("7cd0a1c9-8495-4da2-9b6a-8f9eadbc2b3a");
    private static final UUID OWNER = UUID.fromString("1c7a4b63-2e3f-4d4c-9b0a-2f3e4d5c6b7a");
    private static final UUID MEMBER = UUID.fromString("3e9c6d85-4051-4f6e-9d2c-4b5a6f7e8d9c");
    private static final String LEGACY_GROUP = "group101";

    @DynamicPropertySource
    static void jwtPublicKey(DynamicPropertyRegistry registry) {
        TestJwt.registerPublicKey(registry);
    }

    @MockitoBean
    private GroupClient groupClient;

    // No notification-service in these tests; this also lets them count the notifications sent
    @MockitoBean
    private NotificationClient notificationClient;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private DataSource dataSource;

    @Autowired
    private ExpenseRepository expenseRepository;

    @Autowired
    private SettlementRepository settlementRepository;

    @Autowired
    private ExpenseService expenseService;

    @Autowired
    private ExpenseAccessService expenseAccessService;

    @Autowired
    private SettlementAccessService settlementAccessService;

    // The container belongs to this test run only, so clearing it is safe
    @BeforeEach
    void emptyTables() {
        jdbc.execute("DELETE FROM expense_shares");
        jdbc.execute("DELETE FROM expenses");
        jdbc.execute("DELETE FROM settlements");
    }

    // ---------- helpers ----------

    private static GroupView groupA() {
        return group(GROUP_A);
    }

    private static GroupView group(UUID groupId) {
        return new GroupView(groupId, OWNER, List.of(
                new GroupView.Member(OWNER, "OWNER"),
                new GroupView.Member(MEMBER, "MEMBER")));
    }

    /** group-service answers that OWNER and MEMBER belong to the group. */
    private void groupServiceKnows(UUID groupId) {
        when(groupClient.getGroup(eq(groupId), anyString())).thenReturn(group(groupId));
    }

    private static Caller caller(UUID userId) {
        return new Caller(userId, "token-of-" + userId);
    }

    private Expense saveExpense(String groupId, String paidBy, LocalDateTime createdAt, UUID createdBy) {
        return saveExpense(groupId, paidBy, createdAt, createdBy, createdAt.toLocalDate());
    }

    private Expense saveExpense(String groupId, String paidBy, LocalDateTime createdAt, UUID createdBy,
            LocalDate expenseDate) {
        Expense expense = new Expense();
        expense.setExpenseId(UUID.randomUUID().toString());
        expense.setGroupId(groupId);
        expense.setDescription("Expense at " + createdAt);
        expense.setAmount(new BigDecimal("10.00"));
        expense.setExpenseDate(expenseDate);
        expense.setPaidBy(paidBy);
        expense.setSplitType(SplitType.EXACT);
        expense.setCreatedAt(createdAt);
        expense.setCreatedBy(createdBy);
        List<ExpenseShare> shares = new ArrayList<>();
        shares.add(new ExpenseShare(null, expense, paidBy, new BigDecimal("10.00"), null));
        expense.setShares(shares);
        return expenseRepository.save(expense);
    }

    private Settlement saveSettlement(String groupId, String paidBy, String paidTo) {
        return saveSettlement(groupId, paidBy, paidTo, LocalDateTime.now());
    }

    private Settlement saveSettlement(String groupId, String paidBy, String paidTo, LocalDateTime createdAt) {
        Settlement settlement = new Settlement();
        settlement.setSettlementId(UUID.randomUUID().toString());
        settlement.setGroupId(groupId);
        settlement.setPaidBy(paidBy);
        settlement.setPaidTo(paidTo);
        settlement.setAmount(new BigDecimal("5.00"));
        settlement.setStatus(SettlementStatus.PENDING);
        settlement.setCreatedAt(createdAt);
        return settlementRepository.save(settlement);
    }

    private static ExpenseRequest expenseRequest(UUID groupId, UUID paidBy) {
        ExpenseRequest request = new ExpenseRequest();
        request.setGroupId(groupId.toString());
        request.setDescription("Dinner");
        request.setAmount(new BigDecimal("30.00"));
        request.setExpenseDate(LocalDate.of(2026, 11, 30));
        request.setPaidBy(paidBy.toString());
        request.setSplitType(SplitType.EQUAL);
        List<ExpenseShareRequest> shares = new ArrayList<>();
        for (UUID participant : List.of(OWNER, MEMBER)) {
            ExpenseShareRequest share = new ExpenseShareRequest();
            share.setUserId(participant.toString());
            shares.add(share);
        }
        request.setShares(shares);
        return request;
    }

    /** Expense history: unsorted, the repository query fixes the order (as the controller does). */
    private static PageRequest expensePage(int page, int size) {
        return PageRequest.of(page, size);
    }

    /** Settlement history: newest first, ties by ID (as the controller does). */
    private static PageRequest settlementPage(int page, int size) {
        return PageRequest.of(page, size, Sort.by(Sort.Order.desc("createdAt"), Sort.Order.asc("settlementId")));
    }

    // ---------- Flyway ----------

    @Nested
    class Migration {

        @Test
        void v1ToV4AreApplied() {
            List<String> versions = jdbc.queryForList(
                    "SELECT version FROM flyway_schema_history WHERE success ORDER BY installed_rank",
                    String.class);

            assertThat(versions).containsExactly("1", "2", "3", "4");
        }

        @Test
        void idempotencyKeyIsANullableColumnThatIsUniquePerGroup() {
            Map<String, Object> column = jdbc.queryForMap("""
                    SELECT data_type, is_nullable, character_maximum_length FROM information_schema.columns
                    WHERE table_name = 'settlements' AND column_name = 'idempotency_key'
                    """);
            assertThat(column).containsEntry("data_type", "character varying")
                    .containsEntry("is_nullable", "YES").containsEntry("character_maximum_length", 100);

            assertThat(jdbc.queryForObject("""
                    SELECT count(*) FROM information_schema.table_constraints
                    WHERE table_name = 'settlements' AND constraint_type = 'UNIQUE'
                      AND constraint_name = 'uk_settlements_group_idempotency_key'
                    """, Integer.class)).isEqualTo(1);
        }

        @Test
        void createdByIsANullableUuidColumn() {
            Map<String, Object> column = jdbc.queryForMap("""
                    SELECT data_type, is_nullable FROM information_schema.columns
                    WHERE table_name = 'expenses' AND column_name = 'created_by'
                    """);

            assertThat(column).containsEntry("data_type", "uuid").containsEntry("is_nullable", "YES");
        }

        @Test
        void dateNoteAndCategoryAreNullableColumns() {
            List<Map<String, Object>> columns = jdbc.queryForList("""
                    SELECT column_name, data_type, is_nullable, character_maximum_length, column_default
                    FROM information_schema.columns
                    WHERE table_name = 'expenses' AND column_name IN ('expense_date', 'note', 'category')
                    ORDER BY column_name
                    """);

            assertThat(columns).hasSize(3);
            assertThat(columns.get(0)).containsEntry("column_name", "category")
                    .containsEntry("data_type", "character varying").containsEntry("character_maximum_length", 50);
            assertThat(columns.get(1)).containsEntry("column_name", "expense_date")
                    .containsEntry("data_type", "date");
            assertThat(columns.get(2)).containsEntry("column_name", "note")
                    .containsEntry("data_type", "character varying").containsEntry("character_maximum_length", 500);
            assertThat(columns).allSatisfy(column -> {
                assertThat(column).containsEntry("is_nullable", "YES");
                assertThat(column.get("column_default")).isNull();
            });
        }

        // Runs V1, inserts rows shaped like the legacy data, then runs V2 and V3 and checks
        // nothing about those rows changed. Uses its own schema inside the disposable container.
        @Test
        void v2AndV3LeaveExistingRowsUnchanged() {
            String schema = "upgrade_check";
            Flyway.configure().dataSource(dataSource).schemas(schema).target("1").load().migrate();

            jdbc.update("INSERT INTO " + schema + ".expenses VALUES "
                    + "('legacy-e1', 'group101', 'Old dinner', 60.00, 'user1', 'EQUAL', '2026-01-01 10:00')");
            jdbc.update("INSERT INTO " + schema + ".expense_shares (expense_id, user_id, amount) VALUES "
                    + "('legacy-e1', 'user1', 30.00), ('legacy-e1', 'user2', 30.00)");
            jdbc.update("INSERT INTO " + schema + ".settlements VALUES "
                    + "('legacy-s1', 'group101', 'user2', 'user1', 30.00, 'CANCELLED', '2026-01-02 10:00')");
            List<Map<String, Object>> before = jdbc.queryForList(
                    "SELECT * FROM " + schema + ".expenses ORDER BY expense_id");
            List<Map<String, Object>> settlementsBefore = jdbc.queryForList(
                    "SELECT * FROM " + schema + ".settlements ORDER BY settlement_id");

            Flyway.configure().dataSource(dataSource).schemas(schema).load().migrate();

            List<Map<String, Object>> after = jdbc.queryForList(
                    "SELECT * FROM " + schema + ".expenses ORDER BY expense_id");
            assertThat(after).hasSize(1);
            Map<String, Object> row = after.get(0);
            assertThat(row).containsAllEntriesOf(before.get(0));
            assertThat(row.get("created_by")).isNull();
            assertThat(row.get("expense_date")).isNull();
            assertThat(row.get("note")).isNull();
            assertThat(row.get("category")).isNull();
            assertThat(jdbc.queryForObject("SELECT count(*) FROM " + schema + ".expense_shares", Integer.class))
                    .isEqualTo(2);
            // V4 only adds the empty idempotency_key column to settlements
            List<Map<String, Object>> settlementsAfter =
                    jdbc.queryForList("SELECT * FROM " + schema + ".settlements ORDER BY settlement_id");
            assertThat(settlementsAfter).hasSize(1);
            assertThat(settlementsAfter.get(0)).containsAllEntriesOf(settlementsBefore.get(0));
            assertThat(settlementsAfter.get(0).get("idempotency_key")).isNull();

            jdbc.execute("DROP SCHEMA " + schema + " CASCADE");
        }
    }

    // ---------- payments retried with an Idempotency-Key ----------

    @Nested
    class IdempotentPayments {

        private SettlementRequest payment() {
            SettlementRequest payment = new SettlementRequest();
            payment.setGroupId(GROUP_A.toString());
            payment.setPaidBy(MEMBER.toString());
            payment.setPaidTo(OWNER.toString());
            payment.setAmount(new BigDecimal("46.67"));
            return payment;
        }

        private Settlement settlementWithKey(String key) {
            Settlement settlement = new Settlement();
            settlement.setSettlementId(UUID.randomUUID().toString());
            settlement.setGroupId(GROUP_A.toString());
            settlement.setPaidBy(MEMBER.toString());
            settlement.setPaidTo(OWNER.toString());
            settlement.setAmount(new BigDecimal("5.00"));
            settlement.setStatus(SettlementStatus.PENDING);
            settlement.setCreatedAt(LocalDateTime.now());
            settlement.setIdempotencyKey(key);
            return settlement;
        }

        @Test
        void aRetriedPaymentIsStoredOnce() {
            groupServiceKnows(GROUP_A);

            RecordedSettlement first = settlementAccessService.recordSettlement(payment(), "retry-key", caller(MEMBER));
            RecordedSettlement retry = settlementAccessService.recordSettlement(payment(), "retry-key", caller(MEMBER));

            assertThat(first.replayed()).isFalse();
            assertThat(retry.replayed()).isTrue();
            assertThat(retry.settlement().getSettlementId()).isEqualTo(first.settlement().getSettlementId());
            assertThat(settlementRepository.count()).isEqualTo(1);
        }

        @Test
        void copiesArrivingAtTheSameMomentAreStoredOnce() throws Exception {
            groupServiceKnows(GROUP_A);
            int copies = 8;
            CountDownLatch start = new CountDownLatch(1);
            ExecutorService pool = Executors.newFixedThreadPool(copies);
            try {
                List<Future<RecordedSettlement>> answers = new ArrayList<>();
                for (int i = 0; i < copies; i++) {
                    answers.add(pool.submit(() -> {
                        start.await();
                        return settlementAccessService.recordSettlement(payment(), "same-moment", caller(MEMBER));
                    }));
                }
                start.countDown();

                Set<String> ids = new HashSet<>();
                for (Future<RecordedSettlement> answer : answers) {
                    ids.add(answer.get(30, TimeUnit.SECONDS).settlement().getSettlementId());
                }
                // Every copy got the same payment back, and only one row exists
                assertThat(ids).hasSize(1);
                assertThat(settlementRepository.count()).isEqualTo(1);
            } finally {
                pool.shutdownNow();
            }
        }

        @Test
        void theDatabaseRefusesASecondPaymentWithTheSameKeyInAGroup() {
            settlementRepository.saveAndFlush(settlementWithKey("db-key"));

            assertThatThrownBy(() -> settlementRepository.saveAndFlush(settlementWithKey("db-key")))
                    .isInstanceOf(DataIntegrityViolationException.class);
        }

        @Test
        void paymentsWithoutAKeyAreNotLimited() {
            settlementRepository.saveAndFlush(settlementWithKey(null));
            settlementRepository.saveAndFlush(settlementWithKey(null));

            assertThat(settlementRepository.count()).isEqualTo(2);
        }
    }

    // ---------- stored fields ----------

    @Test
    void creatorIsStoredAndReadBack() {
        when(groupClient.getGroup(GROUP_A, caller(MEMBER).token())).thenReturn(groupA());

        ExpenseResponse created = expenseAccessService.createExpense(expenseRequest(GROUP_A, OWNER), caller(MEMBER));

        assertThat(expenseService.findExpenseAccess(created.getExpenseId()))
                .hasValueSatisfying(access -> assertThat(access.createdBy()).isEqualTo(MEMBER));
        assertThat(jdbc.queryForObject("SELECT created_by FROM expenses WHERE expense_id = ?",
                UUID.class, created.getExpenseId())).isEqualTo(MEMBER);
    }

    @Test
    void dateNoteAndCategoryAreStoredAndReadBack() {
        when(groupClient.getGroup(GROUP_A, caller(MEMBER).token())).thenReturn(groupA());
        ExpenseRequest request = expenseRequest(GROUP_A, OWNER);
        request.setNote("Birthday dinner");
        request.setCategory("Food");

        ExpenseResponse created = expenseAccessService.createExpense(request, caller(MEMBER));
        ExpenseResponse read = expenseAccessService.getExpenseById(created.getExpenseId(), caller(MEMBER));

        assertThat(read.getExpenseDate()).isEqualTo(LocalDate.of(2026, 11, 30));
        assertThat(read.getNote()).isEqualTo("Birthday dinner");
        assertThat(read.getCategory()).isEqualTo("Food");
    }

    // ---------- group history and paging ----------

    @Nested
    class GroupHistory {

        @BeforeEach
        void callerIsAMemberOfGroupA() {
            groupServiceKnows(GROUP_A);
        }

        @Test
        void expensePagesCountOnlyTheRequestedGroup() {
            LocalDateTime base = LocalDateTime.of(2026, 12, 1, 12, 0);
            List<String> wanted = new ArrayList<>();
            for (int i = 0; i < 7; i++) {
                wanted.add(saveExpense(GROUP_A.toString(), MEMBER.toString(), base.plusHours(i), MEMBER)
                        .getExpenseId());
            }
            for (int i = 0; i < 4; i++) {
                saveExpense(GROUP_B.toString(), MEMBER.toString(), base.plusHours(20 + i), MEMBER);
                saveExpense(LEGACY_GROUP, "user1", base.plusHours(30 + i), null);
            }

            Page<ExpenseResponse> page = expenseAccessService.getGroupExpenses(
                    GROUP_A.toString(), expensePage(1, 3), caller(MEMBER));

            assertThat(page.getTotalElements()).isEqualTo(7);
            assertThat(page.getTotalPages()).isEqualTo(3);
            assertThat(page.getNumber()).isEqualTo(1);
            // newest first: A+6, A+5, A+4 | A+3, A+2, A+1 | A+0
            assertThat(page.getContent()).extracting(ExpenseResponse::getCreatedAt)
                    .containsExactly(base.plusHours(3), base.plusHours(2), base.plusHours(1));
            assertThat(page.getContent()).allSatisfy(expense -> {
                assertThat(expense.getGroupId()).isEqualTo(GROUP_A.toString());
                assertThat(expense.getShares()).hasSize(1);
            });

            // every page together is exactly the group's expenses, none twice
            List<String> all = new ArrayList<>();
            for (int p = 0; p < page.getTotalPages(); p++) {
                expenseAccessService.getGroupExpenses(GROUP_A.toString(), expensePage(p, 3), caller(MEMBER))
                        .forEach(expense -> all.add(expense.getExpenseId()));
            }
            assertThat(all).containsExactlyInAnyOrderElementsOf(wanted);
        }

        @Test
        void expensesCreatedAtTheSameMomentArePagedWithoutOverlap() {
            LocalDateTime sameMoment = LocalDateTime.of(2026, 12, 1, 12, 0);
            List<String> wanted = new ArrayList<>();
            for (int i = 0; i < 5; i++) {
                wanted.add(saveExpense(GROUP_A.toString(), MEMBER.toString(), sameMoment, MEMBER).getExpenseId());
            }

            List<String> all = new ArrayList<>();
            for (int p = 0; p < 3; p++) {
                expenseAccessService.getGroupExpenses(GROUP_A.toString(), expensePage(p, 2), caller(MEMBER))
                        .forEach(expense -> all.add(expense.getExpenseId()));
            }
            assertThat(all).containsExactlyElementsOf(wanted.stream().sorted().toList());
        }

        @Test
        void upperCaseGroupIdFindsTheGroup() {
            saveExpense(GROUP_A.toString(), MEMBER.toString(), LocalDateTime.now(), MEMBER);

            Page<ExpenseResponse> page = expenseAccessService.getGroupExpenses(
                    GROUP_A.toString().toUpperCase(java.util.Locale.ROOT), expensePage(0, 10), caller(MEMBER));

            assertThat(page.getTotalElements()).isEqualTo(1);
        }

        @Test
        void settlementPagesCountOnlyTheRequestedGroup() {
            LocalDateTime base = LocalDateTime.of(2026, 12, 1, 12, 0);
            for (int i = 0; i < 4; i++) {
                saveSettlement(GROUP_A.toString(), MEMBER.toString(), OWNER.toString(), base.plusHours(i));
            }
            saveSettlement(GROUP_B.toString(), MEMBER.toString(), OWNER.toString(), base.plusHours(10));
            saveSettlement(LEGACY_GROUP, "user2", "user1", base.plusHours(11));

            Page<SettlementResponse> page = settlementAccessService.getGroupSettlements(
                    GROUP_A.toString(), settlementPage(0, 3), caller(MEMBER));

            assertThat(page.getTotalElements()).isEqualTo(4);
            assertThat(page.getTotalPages()).isEqualTo(2);
            assertThat(page.getContent()).extracting(SettlementResponse::getCreatedAt)
                    .containsExactly(base.plusHours(3), base.plusHours(2), base.plusHours(1));
            assertThat(page.getContent()).allSatisfy(s -> assertThat(s.getGroupId()).isEqualTo(GROUP_A.toString()));
        }

        @Test
        void groupWithoutRecordsHasAnEmptyHistory() {
            groupServiceKnows(GROUP_C);
            saveExpense(GROUP_A.toString(), MEMBER.toString(), LocalDateTime.now(), MEMBER);

            assertThat(expenseAccessService.getGroupExpenses(GROUP_C.toString(), expensePage(0, 10), caller(MEMBER)))
                    .isEmpty();
            assertThat(settlementAccessService.getGroupSettlements(GROUP_C.toString(),
                    settlementPage(0, 10), caller(MEMBER))).isEmpty();
        }

        // expenseDate newest first, undated (legacy-shaped) rows last, then createdAt newest first
        @Test
        void expenseHistoryIsOrderedByExpenseDateThenCreatedAtWithUndatedLast() {
            LocalDate dec5 = LocalDate.of(2026, 12, 5);
            String sameDayOlder = saveExpense(GROUP_A.toString(), MEMBER.toString(),
                    LocalDateTime.of(2026, 12, 1, 10, 0), MEMBER, dec5).getExpenseId();
            String sameDayNewer = saveExpense(GROUP_A.toString(), MEMBER.toString(),
                    LocalDateTime.of(2026, 12, 2, 10, 0), MEMBER, dec5).getExpenseId();
            // entered last, but dated earliest
            String earlierDate = saveExpense(GROUP_A.toString(), MEMBER.toString(),
                    LocalDateTime.of(2026, 12, 10, 10, 0), MEMBER, LocalDate.of(2026, 11, 20)).getExpenseId();
            String undatedNewer = saveExpense(GROUP_A.toString(), MEMBER.toString(),
                    LocalDateTime.of(2026, 12, 20, 10, 0), MEMBER, null).getExpenseId();
            String undatedOlder = saveExpense(GROUP_A.toString(), MEMBER.toString(),
                    LocalDateTime.of(2026, 12, 15, 10, 0), MEMBER, null).getExpenseId();

            List<String> all = new ArrayList<>();
            for (int p = 0; p < 3; p++) {
                expenseAccessService.getGroupExpenses(GROUP_A.toString(), expensePage(p, 2), caller(MEMBER))
                        .forEach(expense -> all.add(expense.getExpenseId()));
            }

            assertThat(all).containsExactly(sameDayNewer, sameDayOlder, earlierDate, undatedNewer, undatedOlder);
        }
    }

    // ---------- balances, debts and settling up ----------

    @Test
    void balancesAndDebtsAddUpToTheCentAndFollowPayments() {
        when(groupClient.getGroup(any(UUID.class), anyString())).thenReturn(groupA());
        Caller member = caller(MEMBER);

        // 100.00 split equally between OWNER and MEMBER, paid by OWNER; 10.00 by MEMBER, split 3.33/6.67
        ExpenseRequest dinner = expenseRequest(GROUP_A, OWNER);
        dinner.setAmount(new BigDecimal("100.00"));
        expenseAccessService.createExpense(dinner, member);
        ExpenseRequest taxi = expenseRequest(GROUP_A, MEMBER);
        taxi.setAmount(new BigDecimal("10.00"));
        taxi.setSplitType(SplitType.EXACT);
        taxi.getShares().get(0).setAmount(new BigDecimal("3.33"));
        taxi.getShares().get(1).setAmount(new BigDecimal("6.67"));
        expenseAccessService.createExpense(taxi, member);

        // OWNER: paid 100.00, owes 50.00 + 3.33 -> +46.67 ; MEMBER: paid 10.00, owes 50.00 + 6.67 -> -46.67
        List<BalanceResponse> balances = expenseAccessService.getBalances(GROUP_A.toString(), member);
        assertThat(balances).extracting(BalanceResponse::getUserId)
                .containsExactly(OWNER.toString(), MEMBER.toString());
        assertThat(balances.get(0).getNetBalance()).isEqualByComparingTo("46.67");
        assertThat(balances.get(1).getNetBalance()).isEqualByComparingTo("-46.67");
        List<DebtResponse> debts = expenseAccessService.getSimplifiedDebts(GROUP_A.toString(), member);
        assertThat(debts).singleElement().satisfies(debt -> {
            assertThat(debt.getDebtorId()).isEqualTo(MEMBER.toString());
            assertThat(debt.getCreditorId()).isEqualTo(OWNER.toString());
            assertThat(debt.getAmount()).isEqualByComparingTo("46.67");
        });

        // MEMBER pays it back; it only counts once OWNER confirms it as SETTLED
        Caller owner = caller(OWNER);
        SettlementRequest payment = new SettlementRequest();
        payment.setGroupId(GROUP_A.toString());
        payment.setPaidBy(MEMBER.toString());
        payment.setPaidTo(OWNER.toString());
        payment.setAmount(new BigDecimal("46.67"));

        // A first attempt that OWNER says never arrived: PENDING, CLAIMED and CANCELLED never count
        SettlementResponse failed = settlementAccessService.createSettlement(payment, member);
        assertThat(expenseAccessService.getSimplifiedDebts(GROUP_A.toString(), member)).hasSize(1);
        settlementAccessService.claimPayment(failed.getSettlementId(), member);
        assertThat(expenseAccessService.getSimplifiedDebts(GROUP_A.toString(), member)).hasSize(1);
        settlementAccessService.cancelPayment(failed.getSettlementId(), owner);
        assertThat(expenseAccessService.getSimplifiedDebts(GROUP_A.toString(), member)).singleElement()
                .satisfies(debt -> assertThat(debt.getAmount()).isEqualByComparingTo("46.67"));

        // A second attempt that OWNER confirms
        SettlementResponse paid = settlementAccessService.createSettlement(payment, member);
        settlementAccessService.claimPayment(paid.getSettlementId(), member);
        assertThat(expenseAccessService.getSimplifiedDebts(GROUP_A.toString(), member)).hasSize(1);

        assertThat(settlementAccessService.confirmPayment(paid.getSettlementId(), owner).getStatus())
                .isEqualTo(SettlementStatus.SETTLED);

        assertThat(expenseAccessService.getSimplifiedDebts(GROUP_A.toString(), member)).isEmpty();
        assertThat(expenseAccessService.getBalances(GROUP_A.toString(), member))
                .allSatisfy(balance -> assertThat(balance.getNetBalance()).isEqualByComparingTo("0"));
    }

    @Test
    void sharesWithMoreThanTwoDecimalsAreNeverStored() {
        // bypasses request validation on purpose: the service itself must refuse to round
        when(groupClient.getGroup(GROUP_A, caller(MEMBER).token())).thenReturn(groupA());
        ExpenseRequest request = expenseRequest(GROUP_A, OWNER);
        request.setAmount(new BigDecimal("10.000"));
        request.setSplitType(SplitType.EXACT);
        request.getShares().get(0).setAmount(new BigDecimal("3.333"));
        request.getShares().get(1).setAmount(new BigDecimal("6.667"));

        assertThatThrownBy(() -> expenseAccessService.createExpense(request, caller(MEMBER)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Exact share amounts must have at most 2 decimal places");
        assertThat(expenseRepository.count()).isZero();
    }

    // ---------- legacy records ----------

    @Nested
    class LegacyRecords {

        @Test
        void legacyRecordsCannotBeReadOrChangedAndAreNeverSentToGroupService() {
            Expense legacyExpense = saveExpense(LEGACY_GROUP, "user1", LocalDateTime.now(), null);
            Settlement legacySettlement = saveSettlement(LEGACY_GROUP, "user2", "user1");
            Caller owner = caller(OWNER);
            String legacyExpenseId = legacyExpense.getExpenseId();
            String legacySettlementId = legacySettlement.getSettlementId();

            // membership of a legacy group cannot be checked, so its records are not shown
            assertThatThrownBy(() -> expenseAccessService.getExpenseById(legacyExpenseId, owner))
                    .isInstanceOf(ExpenseNotFoundException.class);
            assertThatThrownBy(() -> settlementAccessService.getSettlementById(legacySettlementId, owner))
                    .isInstanceOf(SettlementNotFoundException.class);
            assertThatThrownBy(() -> expenseAccessService.getGroupExpenses(LEGACY_GROUP, expensePage(0, 10), owner))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessage("Group ID must be a valid UUID");
            assertThatThrownBy(() -> settlementAccessService.getGroupSettlements(
                    LEGACY_GROUP, settlementPage(0, 10), owner))
                    .isInstanceOf(IllegalArgumentException.class);
            assertThatThrownBy(() -> expenseAccessService.getBalances(LEGACY_GROUP, owner))
                    .isInstanceOf(IllegalArgumentException.class);
            assertThatThrownBy(() -> expenseAccessService.getSimplifiedDebts(LEGACY_GROUP, owner))
                    .isInstanceOf(IllegalArgumentException.class);

            // D3: editing or deleting a legacy expense stays 404
            assertThatThrownBy(() -> expenseAccessService.updateExpense(
                    legacyExpenseId, expenseRequest(GROUP_A, OWNER), owner))
                    .isInstanceOf(ExpenseNotFoundException.class);
            assertThatThrownBy(() -> expenseAccessService.deleteExpense(legacyExpenseId, owner))
                    .isInstanceOf(ExpenseNotFoundException.class);

            verifyNoInteractions(groupClient);
            Map<String, Object> expenseRow = jdbc.queryForMap(
                    "SELECT group_id, paid_by, description, created_by FROM expenses WHERE expense_id = ?",
                    legacyExpenseId);
            assertThat(expenseRow).containsEntry("group_id", LEGACY_GROUP).containsEntry("paid_by", "user1");
            assertThat(expenseRow.get("created_by")).isNull();
            assertThat(jdbc.queryForObject("SELECT status FROM settlements WHERE settlement_id = ?",
                    String.class, legacySettlementId)).isEqualTo("PENDING");
        }

        @Test
        void existingCancelledSettlementsStillLoadButCannotBeClaimedOrSettled() {
            groupServiceKnows(GROUP_A);
            Settlement cancelled = saveSettlement(GROUP_A.toString(), MEMBER.toString(), OWNER.toString());
            jdbc.update("UPDATE settlements SET status = 'CANCELLED' WHERE settlement_id = ?",
                    cancelled.getSettlementId());

            assertThat(settlementAccessService.getSettlementById(cancelled.getSettlementId(), caller(MEMBER))
                    .getStatus()).isEqualTo(SettlementStatus.CANCELLED);
            assertThatThrownBy(() -> settlementAccessService.claimPayment(
                    cancelled.getSettlementId(), caller(MEMBER)))
                    .isInstanceOf(SettlementStateConflictException.class)
                    .hasMessage("This payment was cancelled, so it can't be marked as paid.");
            assertThatThrownBy(() -> settlementAccessService.updateSettlementStatus(
                    cancelled.getSettlementId(), SettlementStatus.COMPLETED, caller(OWNER)))
                    .isInstanceOf(SettlementStateConflictException.class)
                    .hasMessage("This payment was cancelled, so it can't be confirmed as received.");
            verifyNoInteractions(notificationClient);
            assertThat(jdbc.queryForObject("SELECT status FROM settlements WHERE settlement_id = ?",
                    String.class, cancelled.getSettlementId())).isEqualTo("CANCELLED");
        }
    }

    @Test
    void nonMemberCannotChangeASettlementAndItStaysPending() {
        UUID outsider = UUID.fromString("6bcf90b8-7384-4c91-8a5f-7e8d9cab1a2f");
        groupServiceKnows(GROUP_A);
        Settlement pending = saveSettlement(GROUP_A.toString(), MEMBER.toString(), OWNER.toString());
        String settlementId = pending.getSettlementId();

        assertThatThrownBy(() -> settlementAccessService.claimPayment(settlementId, caller(outsider)))
                .isInstanceOf(SettlementNotFoundException.class);
        assertThatThrownBy(() -> settlementAccessService.updateSettlementStatus(
                settlementId, SettlementStatus.COMPLETED, caller(outsider)))
                .isInstanceOf(SettlementNotFoundException.class);
        assertThat(jdbc.queryForObject("SELECT status FROM settlements WHERE settlement_id = ?",
                String.class, settlementId)).isEqualTo("PENDING");

        // the receiver cannot claim it for the payer, and the payer cannot confirm it
        assertThatThrownBy(() -> settlementAccessService.claimPayment(settlementId, caller(OWNER)))
                .isInstanceOf(OperationNotPermittedException.class);
        assertThat(settlementAccessService.claimPayment(settlementId, caller(MEMBER)).getStatus())
                .isEqualTo(SettlementStatus.CLAIMED);
        assertThatThrownBy(() -> settlementAccessService.confirmPayment(settlementId, caller(MEMBER)))
                .isInstanceOf(OperationNotPermittedException.class);
        assertThat(settlementAccessService.confirmPayment(settlementId, caller(OWNER)).getStatus())
                .isEqualTo(SettlementStatus.SETTLED);
        assertThat(jdbc.queryForObject("SELECT status FROM settlements WHERE settlement_id = ?",
                String.class, settlementId)).isEqualTo("SETTLED");
    }

    // The row lock in SettlementRepository.findByIdForUpdate: only one request sees PENDING
    @Test
    void aPaymentClaimedByManyRequestsAtOnceIsAnnouncedOnce() throws Exception {
        groupServiceKnows(GROUP_A);
        String settlementId = saveSettlement(GROUP_A.toString(), MEMBER.toString(), OWNER.toString())
                .getSettlementId();
        int copies = 8;
        CountDownLatch start = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(copies);
        try {
            List<Future<SettlementResponse>> answers = new ArrayList<>();
            for (int i = 0; i < copies; i++) {
                answers.add(pool.submit(() -> {
                    start.await();
                    return settlementAccessService.claimPayment(settlementId, caller(MEMBER));
                }));
            }
            start.countDown();
            for (Future<SettlementResponse> answer : answers) {
                assertThat(answer.get(30, TimeUnit.SECONDS).getStatus()).isEqualTo(SettlementStatus.CLAIMED);
            }
        } finally {
            pool.shutdownNow();
        }

        verify(notificationClient, times(1)).paymentClaimed(any(), any(), any());
        // Claiming it again later notifies nobody either
        settlementAccessService.claimPayment(settlementId, caller(MEMBER));
        verify(notificationClient, times(1)).paymentClaimed(any(), any(), any());
        // and the receiver's confirmation sends no notification at all
        settlementAccessService.confirmPayment(settlementId, caller(OWNER));
        verify(notificationClient, times(1)).paymentClaimed(any(), any(), any());
        verify(notificationClient, never()).paymentCancelled(any(), any(), any());
    }

    // ---------- group-service is never called inside a transaction ----------

    @Test
    void groupServiceIsAlwaysCalledOutsideDatabaseTransactions() {
        AtomicInteger calls = new AtomicInteger();
        when(groupClient.getGroup(any(UUID.class), anyString())).thenAnswer(invocation -> {
            calls.incrementAndGet();
            assertThat(TransactionSynchronizationManager.isActualTransactionActive())
                    .as("group-service called inside a database transaction")
                    .isFalse();
            return groupA();
        });
        Caller member = caller(MEMBER);
        Caller owner = caller(OWNER);

        ExpenseResponse created = expenseAccessService.createExpense(expenseRequest(GROUP_A, MEMBER), member);
        expenseAccessService.getExpenseById(created.getExpenseId(), member);
        expenseAccessService.getGroupExpenses(GROUP_A.toString(), expensePage(0, 10), member);
        expenseAccessService.updateExpense(created.getExpenseId(), expenseRequest(GROUP_A, OWNER), member);
        expenseAccessService.getSimplifiedDebts(GROUP_A.toString(), member);
        expenseAccessService.getBalances(GROUP_A.toString(), member);
        expenseAccessService.deleteExpense(created.getExpenseId(), owner);

        SettlementRequest settlement = new SettlementRequest();
        settlement.setGroupId(GROUP_A.toString());
        settlement.setPaidBy(MEMBER.toString());
        settlement.setPaidTo(OWNER.toString());
        settlement.setAmount(new BigDecimal("15.00"));
        SettlementResponse paid = settlementAccessService.createSettlement(settlement, member);
        settlementAccessService.getSettlementById(paid.getSettlementId(), member);
        settlementAccessService.getGroupSettlements(GROUP_A.toString(), settlementPage(0, 10), member);
        settlementAccessService.claimPayment(paid.getSettlementId(), member);
        settlementAccessService.confirmPayment(paid.getSettlementId(), owner);

        // every call asks group-service: 6 changes (incl. claiming and confirming the payment), 6 reads
        assertThat(calls.get()).isEqualTo(12);
        assertThat(expenseRepository.count()).isZero();
        assertThat(settlementRepository.count()).isEqualTo(1);
    }
}
