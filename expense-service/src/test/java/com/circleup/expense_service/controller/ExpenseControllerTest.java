package com.circleup.expense_service.controller;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.hasSize;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.circleup.expense_service.dto.BalanceResponse;
import com.circleup.expense_service.dto.DebtResponse;
import com.circleup.expense_service.dto.ExpenseRequest;
import com.circleup.expense_service.dto.ExpenseResponse;
import com.circleup.expense_service.dto.ExpenseShareResponse;
import com.circleup.expense_service.enums.SplitType;
import com.circleup.expense_service.exception.ExpenseNotFoundException;
import com.circleup.expense_service.exception.GroupNotAccessibleException;
import com.circleup.expense_service.exception.GroupServiceUnavailableException;
import com.circleup.expense_service.exception.OperationNotPermittedException;
import com.circleup.expense_service.exception.RecordChangedException;
import com.circleup.expense_service.security.AuthenticatedRequests;
import com.circleup.expense_service.security.Caller;
import com.circleup.expense_service.security.TestJwt;
import com.circleup.expense_service.service.ExpenseAccessService;

import tools.jackson.databind.json.JsonMapper;

@WebMvcTest(ExpenseController.class)
// Real security config; every request carries a valid test JWT (see AuthenticatedRequests)
@Import(AuthenticatedRequests.class)
class ExpenseControllerTest {

    private static final String BASE_URL = "/api/expenses";
    private static final String GROUP_ID = "0b6f3a52-1d2e-4c3b-8a9f-1e2d3c4b5a69";
    private static final String ALICE = "1c7a4b63-2e3f-4d4c-9b0a-2f3e4d5c6b7a";
    private static final String BOB = "2d8b5c74-3f40-4e5d-8c1b-3a4f5e6d7c8b";
    private static final String CAROL = "3e9c6d85-4051-4f6e-9d2c-4b5a6f7e8d9c";
    /** Someone a client might try to name as an expense's creator. */
    private static final String MALLORY = "9a8b7c6d-5e4f-4a3b-8c2d-1e0f9a8b7c6d";
    private static final String EXPENSE_ID = "expense-1";
    private static final LocalDateTime CREATED_AT = LocalDateTime.of(2026, 12, 1, 18, 30, 15);
    private static final LocalDate EXPENSE_DATE = LocalDate.of(2026, 11, 30);

    private static final String EQUAL_REQUEST_JSON = """
            {
              "groupId": "%s",
              "description": "Dinner",
              "amount": 90.00,
              "expenseDate": "2026-11-30",
              "paidBy": "%s",
              "splitType": "EQUAL",
              "shares": [
                {"userId": "%s"},
                {"userId": "%s"},
                {"userId": "%s"}
              ]
            }
            """.formatted(GROUP_ID, ALICE, ALICE, BOB, CAROL);

    private static final String EXACT_REQUEST_JSON = """
            {
              "groupId": "%s",
              "description": "Dinner + dessert",
              "amount": 120.00,
              "expenseDate": "2026-11-30",
              "paidBy": "%s",
              "splitType": "EXACT",
              "shares": [
                {"userId": "%s", "amount": 70.00},
                {"userId": "%s", "amount": 50.00}
              ]
            }
            """.formatted(GROUP_ID, BOB, ALICE, BOB);

    private static final String PERCENTAGE_REQUEST_JSON = """
            {
              "groupId": "%s",
              "description": "Groceries",
              "amount": 80.00,
              "expenseDate": "2026-11-30",
              "paidBy": "%s",
              "splitType": "PERCENTAGE",
              "shares": [
                {"userId": "%s", "percentage": 25},
                {"userId": "%s", "percentage": 75}
              ]
            }
            """.formatted(GROUP_ID, CAROL, ALICE, CAROL);

    /** Default paging of the history endpoint: page 0 of 10, newest first, ties by ID. */
    // Unsorted: the repository query orders expense history (expenseDate newest first, undated
    // last, then createdAt newest first), so the controller passes no sort of its own.
    private static final Pageable DEFAULT_HISTORY_PAGE = PageRequest.of(0, 10);

    @DynamicPropertySource
    static void jwtPublicKey(DynamicPropertyRegistry registry) {
        TestJwt.registerPublicKey(registry);
    }

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private ExpenseAccessService expenseAccessService;

    // ---------- helpers ----------

    private static BigDecimal bd(String value) {
        return new BigDecimal(value);
    }

    private static ExpenseShareResponse shareResponse(String userId, String amount, String percentage) {
        ExpenseShareResponse share = new ExpenseShareResponse();
        share.setUserId(userId);
        share.setAmount(bd(amount));
        share.setPercentage(percentage == null ? null : bd(percentage));
        return share;
    }

    private static ExpenseResponse expenseResponse(
            String expenseId, String description, String amount, String paidBy,
            SplitType splitType, LocalDateTime createdAt, List<ExpenseShareResponse> shares) {

        ExpenseResponse response = new ExpenseResponse();
        response.setExpenseId(expenseId);
        response.setGroupId(GROUP_ID);
        response.setDescription(description);
        response.setAmount(bd(amount));
        response.setExpenseDate(EXPENSE_DATE);
        response.setPaidBy(paidBy);
        response.setSplitType(splitType);
        response.setCreatedAt(createdAt);
        response.setShares(shares);
        return response;
    }

    private static ExpenseResponse dinnerResponse() {
        return expenseResponse(EXPENSE_ID, "Dinner", "90.00", ALICE, SplitType.EQUAL, CREATED_AT,
                List.of(
                        shareResponse(ALICE, "30.00", null),
                        shareResponse(BOB, "30.00", null),
                        shareResponse(CAROL, "30.00", null)));
    }

    private static DebtResponse debt(String debtor, String creditor, String amount) {
        DebtResponse debt = new DebtResponse();
        debt.setGroupId(GROUP_ID);
        debt.setDebtorId(debtor);
        debt.setCreditorId(creditor);
        debt.setAmount(bd(amount));
        return debt;
    }

    private static BalanceResponse balance(String userId, String paid, String owed, String net) {
        BalanceResponse balance = new BalanceResponse();
        balance.setUserId(userId);
        balance.setGroupId(GROUP_ID);
        balance.setTotalPaid(bd(paid));
        balance.setTotalOwed(bd(owed));
        balance.setNetBalance(bd(net));
        return balance;
    }

    private static Caller testCaller() {
        return any(Caller.class);
    }

    // ---------- POST /api/expenses ----------

    @Test
    void createExpenseReturns201WithResponseBody() throws Exception {
        when(expenseAccessService.createExpense(any(ExpenseRequest.class), testCaller()))
                .thenReturn(dinnerResponse());

        mockMvc.perform(post(BASE_URL)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(EQUAL_REQUEST_JSON))
                .andExpect(status().isCreated())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andExpect(jsonPath("$.expenseId").value(EXPENSE_ID))
                .andExpect(jsonPath("$.groupId").value(GROUP_ID))
                .andExpect(jsonPath("$.description").value("Dinner"))
                .andExpect(jsonPath("$.amount").value(90.00))
                .andExpect(jsonPath("$.expenseDate").value("2026-11-30"))
                .andExpect(jsonPath("$.paidBy").value(ALICE))
                .andExpect(jsonPath("$.splitType").value("EQUAL"))
                .andExpect(jsonPath("$.createdAt").value("2026-12-01T18:30:15"))
                .andExpect(jsonPath("$.shares", hasSize(3)))
                .andExpect(jsonPath("$.shares[0].userId").value(ALICE))
                .andExpect(jsonPath("$.shares[0].amount").value(30.00))
                .andExpect(jsonPath("$.shares[2].userId").value(CAROL))
                // DTO only: no back-reference to the parent expense, and no creator field
                .andExpect(jsonPath("$.shares[0].expense").doesNotExist())
                .andExpect(jsonPath("$.shares[0].id").doesNotExist())
                .andExpect(jsonPath("$.createdBy").doesNotExist());

        ArgumentCaptor<ExpenseRequest> captor = ArgumentCaptor.forClass(ExpenseRequest.class);
        verify(expenseAccessService).createExpense(captor.capture(), testCaller());
        ExpenseRequest sent = captor.getValue();

        assertThat(sent.getGroupId()).isEqualTo(GROUP_ID);
        assertThat(sent.getDescription()).isEqualTo("Dinner");
        assertThat(sent.getAmount()).isEqualByComparingTo("90.00");
        assertThat(sent.getExpenseDate()).isEqualTo(EXPENSE_DATE);
        assertThat(sent.getNote()).isNull();
        assertThat(sent.getCategory()).isNull();
        assertThat(sent.getPaidBy()).isEqualTo(ALICE);
        assertThat(sent.getSplitType()).isEqualTo(SplitType.EQUAL);
        assertThat(sent.getShares()).extracting("userId").containsExactly(ALICE, BOB, CAROL);
        verifyNoMoreInteractions(expenseAccessService);
    }

    @Test
    void createPercentageExpenseReturnsShareAmountsAndPercentages() throws Exception {
        when(expenseAccessService.createExpense(any(ExpenseRequest.class), testCaller())).thenReturn(
                expenseResponse(EXPENSE_ID, "Groceries", "80.00", CAROL, SplitType.PERCENTAGE, CREATED_AT,
                        List.of(
                                shareResponse(ALICE, "20.00", "25"),
                                shareResponse(CAROL, "60.00", "75"))));

        mockMvc.perform(post(BASE_URL).contentType(MediaType.APPLICATION_JSON).content(PERCENTAGE_REQUEST_JSON))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.splitType").value("PERCENTAGE"))
                .andExpect(jsonPath("$.shares[0].amount").value(20.00))
                .andExpect(jsonPath("$.shares[0].percentage").value(25))
                .andExpect(jsonPath("$.shares[1].amount").value(60.00))
                .andExpect(jsonPath("$.shares[1].percentage").value(75));

        ArgumentCaptor<ExpenseRequest> captor = ArgumentCaptor.forClass(ExpenseRequest.class);
        verify(expenseAccessService).createExpense(captor.capture(), testCaller());
        assertThat(captor.getValue().getShares())
                .extracting("percentage")
                .containsExactly(bd("25"), bd("75"));
    }

    @Test
    void noteAndCategoryArePassedOnAndReturned() throws Exception {
        String json = EQUAL_REQUEST_JSON.replace("\"description\"",
                "\"note\": \"Birthday dinner\", \"category\": \"Food\", \"description\"");
        ExpenseResponse response = dinnerResponse();
        response.setNote("Birthday dinner");
        response.setCategory("Food");
        when(expenseAccessService.createExpense(any(ExpenseRequest.class), testCaller())).thenReturn(response);

        mockMvc.perform(post(BASE_URL).contentType(MediaType.APPLICATION_JSON).content(json))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.note").value("Birthday dinner"))
                .andExpect(jsonPath("$.category").value("Food"));

        ArgumentCaptor<ExpenseRequest> captor = ArgumentCaptor.forClass(ExpenseRequest.class);
        verify(expenseAccessService).createExpense(captor.capture(), testCaller());
        assertThat(captor.getValue().getNote()).isEqualTo("Birthday dinner");
        assertThat(captor.getValue().getCategory()).isEqualTo("Food");
    }

    // ---------- GET /api/expenses/{id} ----------

    @Test
    void getExpenseByIdReturns200() throws Exception {
        when(expenseAccessService.getExpenseById(eq(EXPENSE_ID), testCaller())).thenReturn(dinnerResponse());

        mockMvc.perform(get(BASE_URL + "/{id}", EXPENSE_ID))
                .andExpect(status().isOk())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andExpect(jsonPath("$.expenseId").value(EXPENSE_ID))
                .andExpect(jsonPath("$.description").value("Dinner"))
                .andExpect(jsonPath("$.expenseDate").value("2026-11-30"))
                .andExpect(jsonPath("$.createdAt").value("2026-12-01T18:30:15"))
                .andExpect(jsonPath("$.shares", hasSize(3)));

        verify(expenseAccessService).getExpenseById(eq(EXPENSE_ID), testCaller());
        verifyNoMoreInteractions(expenseAccessService);
    }

    // ---------- GET /api/expenses/group/{groupId}?page&size ----------

    @Nested
    class GroupHistory {

        @Test
        void returns200WithPaginationData() throws Exception {
            Pageable expectedPageable = PageRequest.of(1, 2);
            ExpenseResponse newer = expenseResponse("expense-3", "Hotel", "200.00", BOB, SplitType.EXACT,
                    LocalDateTime.of(2026, 12, 3, 10, 0), List.of(shareResponse(BOB, "200.00", null)));
            ExpenseResponse older = expenseResponse("expense-2", "Taxi", "20.00", ALICE, SplitType.EXACT,
                    LocalDateTime.of(2026, 12, 2, 10, 0), List.of(shareResponse(ALICE, "20.00", null)));

            when(expenseAccessService.getGroupExpenses(eq(GROUP_ID), any(Pageable.class), testCaller()))
                    .thenReturn(new PageImpl<>(List.of(newer, older), expectedPageable, 5));

            mockMvc.perform(get(BASE_URL + "/group/{groupId}", GROUP_ID).param("page", "1").param("size", "2"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.content", hasSize(2)))
                    .andExpect(jsonPath("$.content[0].expenseId").value("expense-3"))
                    .andExpect(jsonPath("$.content[0].createdAt").value("2026-12-03T10:00:00"))
                    .andExpect(jsonPath("$.content[1].expenseId").value("expense-2"))
                    .andExpect(jsonPath("$.totalElements").value(5))
                    .andExpect(jsonPath("$.totalPages").value(3))
                    .andExpect(jsonPath("$.number").value(1))
                    .andExpect(jsonPath("$.size").value(2));

            ArgumentCaptor<Pageable> captor = ArgumentCaptor.forClass(Pageable.class);
            verify(expenseAccessService).getGroupExpenses(eq(GROUP_ID), captor.capture(), testCaller());
            assertThat(captor.getValue()).isEqualTo(expectedPageable);
            verifyNoMoreInteractions(expenseAccessService);
        }

        @Test
        void usesDefaultPagination() throws Exception {
            when(expenseAccessService.getGroupExpenses(eq(GROUP_ID), any(Pageable.class), testCaller()))
                    .thenReturn(new PageImpl<>(List.of(dinnerResponse()), DEFAULT_HISTORY_PAGE, 1));

            mockMvc.perform(get(BASE_URL + "/group/{groupId}", GROUP_ID))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.content", hasSize(1)))
                    .andExpect(jsonPath("$.totalElements").value(1))
                    .andExpect(jsonPath("$.number").value(0))
                    .andExpect(jsonPath("$.size").value(10));

            verify(expenseAccessService).getGroupExpenses(eq(GROUP_ID), eq(DEFAULT_HISTORY_PAGE), testCaller());
        }

        @Test
        void nonUuidGroupIdIs400() throws Exception {
            when(expenseAccessService.getGroupExpenses(eq("group101"), any(Pageable.class), testCaller()))
                    .thenThrow(new IllegalArgumentException("Group ID must be a valid UUID"));

            mockMvc.perform(get(BASE_URL + "/group/{groupId}", "group101"))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.message").value("Group ID must be a valid UUID"));
        }

        @Test
        void nonMemberIs404() throws Exception {
            when(expenseAccessService.getGroupExpenses(eq(GROUP_ID), any(Pageable.class), testCaller()))
                    .thenThrow(new GroupNotAccessibleException());

            mockMvc.perform(get(BASE_URL + "/group/{groupId}", GROUP_ID))
                    .andExpect(status().isNotFound())
                    .andExpect(jsonPath("$.message").value("Group not found"));
        }

        @ParameterizedTest
        @MethodSource("com.circleup.expense_service.controller.ExpenseControllerTest#invalidPaging")
        void invalidPagingIsRejected(String page, String size) throws Exception {
            mockMvc.perform(get(BASE_URL + "/group/{groupId}", GROUP_ID).param("page", page).param("size", size))
                    .andExpect(status().isBadRequest());

            verifyNoInteractions(expenseAccessService);
        }
    }

    static Stream<Arguments> invalidPaging() {
        return Stream.of(
                Arguments.of("-1", "10"),
                Arguments.of("0", "0"),
                Arguments.of("0", "101"));
    }

    @Test
    void theOldListOfAllExpensesIsGone() throws Exception {
        // replaced by the group history above (decision D1)
        mockMvc.perform(get(BASE_URL))
                .andExpect(status().isMethodNotAllowed());

        verifyNoInteractions(expenseAccessService);
    }

    // ---------- PUT /api/expenses/{id} ----------

    @Test
    void updateExpenseReturns200() throws Exception {
        when(expenseAccessService.updateExpense(eq(EXPENSE_ID), any(ExpenseRequest.class), testCaller()))
                .thenReturn(expenseResponse(EXPENSE_ID, "Dinner + dessert", "120.00", BOB, SplitType.EXACT,
                        CREATED_AT,
                        List.of(
                                shareResponse(ALICE, "70.00", null),
                                shareResponse(BOB, "50.00", null))));

        mockMvc.perform(put(BASE_URL + "/{id}", EXPENSE_ID)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(EXACT_REQUEST_JSON))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.expenseId").value(EXPENSE_ID))
                .andExpect(jsonPath("$.description").value("Dinner + dessert"))
                .andExpect(jsonPath("$.amount").value(120.00))
                .andExpect(jsonPath("$.paidBy").value(BOB))
                .andExpect(jsonPath("$.splitType").value("EXACT"))
                .andExpect(jsonPath("$.createdAt").value("2026-12-01T18:30:15"))
                .andExpect(jsonPath("$.shares", hasSize(2)))
                .andExpect(jsonPath("$.shares[0].amount").value(70.00))
                .andExpect(jsonPath("$.shares[1].amount").value(50.00));

        ArgumentCaptor<ExpenseRequest> captor = ArgumentCaptor.forClass(ExpenseRequest.class);
        verify(expenseAccessService).updateExpense(eq(EXPENSE_ID), captor.capture(), testCaller());
        assertThat(captor.getValue().getDescription()).isEqualTo("Dinner + dessert");
        assertThat(captor.getValue().getShares())
                .extracting("userId", "amount")
                .containsExactly(
                        org.assertj.core.groups.Tuple.tuple(ALICE, bd("70.00")),
                        org.assertj.core.groups.Tuple.tuple(BOB, bd("50.00")));
        verifyNoMoreInteractions(expenseAccessService);
    }

    // ---------- DELETE /api/expenses/{id} ----------

    @Test
    void deleteExpenseReturns204WithEmptyBody() throws Exception {
        mockMvc.perform(delete(BASE_URL + "/{id}", EXPENSE_ID))
                .andExpect(status().isNoContent())
                .andExpect(content().string(""));

        verify(expenseAccessService).deleteExpense(eq(EXPENSE_ID), testCaller());
        verifyNoMoreInteractions(expenseAccessService);
    }

    // ---------- GET /api/expenses/group/{groupId}/balances ----------

    @Test
    void getGroupBalancesReturns200WithEachMembersBalance() throws Exception {
        when(expenseAccessService.getBalances(eq(GROUP_ID), testCaller())).thenReturn(List.of(
                balance(ALICE, "90.00", "140.00", "-50.00"),
                balance(CAROL, "200.00", "95.00", "105.00")));

        mockMvc.perform(get(BASE_URL + "/group/{groupId}/balances", GROUP_ID))
                .andExpect(status().isOk())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andExpect(jsonPath("$", hasSize(2)))
                .andExpect(jsonPath("$[0].userId").value(ALICE))
                .andExpect(jsonPath("$[0].groupId").value(GROUP_ID))
                .andExpect(jsonPath("$[0].totalPaid").value(90.00))
                .andExpect(jsonPath("$[0].totalOwed").value(140.00))
                .andExpect(jsonPath("$[0].netBalance").value(-50.00))
                .andExpect(jsonPath("$[1].userId").value(CAROL))
                .andExpect(jsonPath("$[1].netBalance").value(105.00));

        verify(expenseAccessService).getBalances(eq(GROUP_ID), testCaller());
        verifyNoMoreInteractions(expenseAccessService);
    }

    // ---------- GET /api/expenses/group/{groupId}/debts ----------

    @Test
    void getGroupDebtsReturns200WithDebtResponses() throws Exception {
        when(expenseAccessService.getSimplifiedDebts(eq(GROUP_ID), testCaller())).thenReturn(List.of(
                debt(ALICE, CAROL, "50.00"),
                debt(BOB, CAROL, "55.25")));

        mockMvc.perform(get(BASE_URL + "/group/{groupId}/debts", GROUP_ID))
                .andExpect(status().isOk())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andExpect(jsonPath("$", hasSize(2)))
                .andExpect(jsonPath("$[0].groupId").value(GROUP_ID))
                .andExpect(jsonPath("$[0].debtorId").value(ALICE))
                .andExpect(jsonPath("$[0].creditorId").value(CAROL))
                .andExpect(jsonPath("$[0].amount").value(50.00))
                .andExpect(jsonPath("$[1].debtorId").value(BOB))
                .andExpect(jsonPath("$[1].creditorId").value(CAROL))
                .andExpect(jsonPath("$[1].amount").value(55.25));

        verify(expenseAccessService).getSimplifiedDebts(eq(GROUP_ID), testCaller());
        verifyNoMoreInteractions(expenseAccessService);
    }

    @Test
    void getGroupDebtsReturnsEmptyArrayWhenSettled() throws Exception {
        when(expenseAccessService.getSimplifiedDebts(eq(GROUP_ID), testCaller())).thenReturn(List.of());

        mockMvc.perform(get(BASE_URL + "/group/{groupId}/debts", GROUP_ID))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(0)));
    }

    // ---------- the caller ----------

    @Test
    void theCallersUserIdAndOriginalTokenArePassedOn() throws Exception {
        String token = TestJwt.validToken();

        mockMvc.perform(delete(BASE_URL + "/{id}", EXPENSE_ID)
                        .header(HttpHeaders.AUTHORIZATION, TestJwt.bearer(token)))
                .andExpect(status().isNoContent());

        ArgumentCaptor<Caller> captor = ArgumentCaptor.forClass(Caller.class);
        verify(expenseAccessService).deleteExpense(eq(EXPENSE_ID), captor.capture());
        assertThat(captor.getValue().userId()).isEqualTo(TestJwt.USER_ID);
        assertThat(captor.getValue().token()).isEqualTo(token);
    }

    @Test
    void everyFinancialReadIsMadeAsTheCaller() throws Exception {
        String token = TestJwt.validToken();
        when(expenseAccessService.getExpenseById(eq(EXPENSE_ID), testCaller())).thenReturn(dinnerResponse());
        when(expenseAccessService.getGroupExpenses(eq(GROUP_ID), any(Pageable.class), testCaller()))
                .thenReturn(new PageImpl<>(List.of(), DEFAULT_HISTORY_PAGE, 0));

        for (String url : List.of(BASE_URL + "/" + EXPENSE_ID, BASE_URL + "/group/" + GROUP_ID,
                BASE_URL + "/group/" + GROUP_ID + "/balances", BASE_URL + "/group/" + GROUP_ID + "/debts")) {
            mockMvc.perform(get(url).header(HttpHeaders.AUTHORIZATION, TestJwt.bearer(token)))
                    .andExpect(status().isOk());
        }

        ArgumentCaptor<Caller> callers = ArgumentCaptor.forClass(Caller.class);
        verify(expenseAccessService).getExpenseById(eq(EXPENSE_ID), callers.capture());
        verify(expenseAccessService).getGroupExpenses(eq(GROUP_ID), any(Pageable.class), callers.capture());
        verify(expenseAccessService).getBalances(eq(GROUP_ID), callers.capture());
        verify(expenseAccessService).getSimplifiedDebts(eq(GROUP_ID), callers.capture());
        assertThat(callers.getAllValues()).hasSize(4).allSatisfy(caller -> {
            assertThat(caller.userId()).isEqualTo(TestJwt.USER_ID);
            assertThat(caller.token()).isEqualTo(token);
        });
    }

    // ---------- request validation ----------

    @Nested
    class UuidValidation {

        @ParameterizedTest
        @ValueSource(strings = {"group-1", "group101", "12345", "1-1-1-1-1",
                "0b6f3a521d2e4c3b8a9f1e2d3c4b5a69", "0b6f3a52-1d2e-4c3b-8a9f-1e2d3c4b5a6"})
        void nonUuidGroupIdIs400(String groupId) throws Exception {
            String json = EQUAL_REQUEST_JSON.replace(GROUP_ID, groupId);

            mockMvc.perform(post(BASE_URL).contentType(MediaType.APPLICATION_JSON).content(json))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.groupId").value("must be a valid UUID"));
            verifyNoInteractions(expenseAccessService);
        }

        @Test
        void nonUuidPayerIs400() throws Exception {
            String json = EQUAL_REQUEST_JSON.replaceFirst("\"paidBy\": \"" + ALICE + "\"", "\"paidBy\": \"alice\"");

            mockMvc.perform(post(BASE_URL).contentType(MediaType.APPLICATION_JSON).content(json))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.paidBy").value("must be a valid UUID"));
            verifyNoInteractions(expenseAccessService);
        }

        @Test
        void nonUuidParticipantIs400() throws Exception {
            String json = EQUAL_REQUEST_JSON.replace("{\"userId\": \"" + CAROL + "\"}", "{\"userId\": \"carol\"}");

            mockMvc.perform(put(BASE_URL + "/{id}", EXPENSE_ID)
                            .contentType(MediaType.APPLICATION_JSON).content(json))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$['shares[2].userId']").value("must be a valid UUID"));
            verifyNoInteractions(expenseAccessService);
        }

        // A client tries to name someone else as the creator. The value is dropped when the
        // request is read, and the only identity passed on is the one from the JWT; the access
        // service then records that caller as the creator (ExpenseAccessServiceTest).
        @Test
        void requestCannotSetTheCreator() throws Exception {
            String json = EQUAL_REQUEST_JSON.replace("\"description\"",
                    "\"createdBy\": \"" + MALLORY + "\", \"description\"");
            when(expenseAccessService.createExpense(any(ExpenseRequest.class), testCaller()))
                    .thenReturn(dinnerResponse());

            mockMvc.perform(post(BASE_URL)
                            .header(HttpHeaders.AUTHORIZATION, TestJwt.bearer(TestJwt.validToken()))
                            .contentType(MediaType.APPLICATION_JSON).content(json))
                    .andExpect(status().isCreated())
                    .andExpect(jsonPath("$.createdBy").doesNotExist());

            ArgumentCaptor<ExpenseRequest> request = ArgumentCaptor.forClass(ExpenseRequest.class);
            ArgumentCaptor<Caller> caller = ArgumentCaptor.forClass(Caller.class);
            verify(expenseAccessService).createExpense(request.capture(), caller.capture());

            assertThat(caller.getValue().userId()).isEqualTo(TestJwt.USER_ID);
            assertThat(caller.getValue().userId().toString()).isNotEqualTo(MALLORY);
            // Nothing that was passed on carries the client's value
            assertThat(JsonMapper.builder().build().writeValueAsString(request.getValue()))
                    .doesNotContain(MALLORY);
        }
    }

    @Nested
    class DateNoteAndCategoryValidation {

        @Test
        void expenseDateIsRequired() throws Exception {
            String json = EQUAL_REQUEST_JSON.replace("\"expenseDate\": \"2026-11-30\",", "");

            mockMvc.perform(post(BASE_URL).contentType(MediaType.APPLICATION_JSON).content(json))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.expenseDate").exists());
            verifyNoInteractions(expenseAccessService);
        }

        @Test
        void expenseDateIsRequiredOnUpdateToo() throws Exception {
            String json = EXACT_REQUEST_JSON.replace("\"expenseDate\": \"2026-11-30\",", "");

            mockMvc.perform(put(BASE_URL + "/{id}", EXPENSE_ID).contentType(MediaType.APPLICATION_JSON).content(json))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.expenseDate").exists());
            verifyNoInteractions(expenseAccessService);
        }

        @Test
        void noteLongerThan500CharactersIs400() throws Exception {
            String json = EQUAL_REQUEST_JSON.replace("\"description\"",
                    "\"note\": \"" + "n".repeat(501) + "\", \"description\"");

            mockMvc.perform(post(BASE_URL).contentType(MediaType.APPLICATION_JSON).content(json))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.note").exists());
            verifyNoInteractions(expenseAccessService);
        }

        @Test
        void categoryLongerThan50CharactersIs400() throws Exception {
            String json = EQUAL_REQUEST_JSON.replace("\"description\"",
                    "\"category\": \"" + "c".repeat(51) + "\", \"description\"");

            mockMvc.perform(post(BASE_URL).contentType(MediaType.APPLICATION_JSON).content(json))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.category").exists());
            verifyNoInteractions(expenseAccessService);
        }

        @Test
        void longestAllowedNoteAndCategoryAreAccepted() throws Exception {
            String json = EQUAL_REQUEST_JSON.replace("\"description\"",
                    "\"note\": \"" + "n".repeat(500) + "\", \"category\": \"" + "c".repeat(50)
                            + "\", \"description\"");
            when(expenseAccessService.createExpense(any(ExpenseRequest.class), testCaller()))
                    .thenReturn(dinnerResponse());

            mockMvc.perform(post(BASE_URL).contentType(MediaType.APPLICATION_JSON).content(json))
                    .andExpect(status().isCreated());
        }
    }

    @Nested
    class CentPrecisionValidation {

        private static final String AMOUNT_MESSAGE = "must have at most 10 whole digits and 2 decimal places";

        @ParameterizedTest
        @ValueSource(strings = {"90.005", "90.001", "0.001"})
        void totalWithMoreThanTwoDecimalsIs400(String amount) throws Exception {
            String json = EQUAL_REQUEST_JSON.replace("\"amount\": 90.00", "\"amount\": " + amount);

            mockMvc.perform(post(BASE_URL).contentType(MediaType.APPLICATION_JSON).content(json))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.amount").value(AMOUNT_MESSAGE));
            verifyNoInteractions(expenseAccessService);
        }

        @Test
        void totalWithTrailingZerosIsAccepted() throws Exception {
            String json = EQUAL_REQUEST_JSON.replace("\"amount\": 90.00", "\"amount\": 90.000");
            when(expenseAccessService.createExpense(any(ExpenseRequest.class), testCaller()))
                    .thenReturn(dinnerResponse());

            mockMvc.perform(post(BASE_URL).contentType(MediaType.APPLICATION_JSON).content(json))
                    .andExpect(status().isCreated());
        }

        @Test
        void totalTooLargeForTheDatabaseIs400() throws Exception {
            String json = EQUAL_REQUEST_JSON.replace("\"amount\": 90.00", "\"amount\": 12345678901.00");

            mockMvc.perform(post(BASE_URL).contentType(MediaType.APPLICATION_JSON).content(json))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.amount").value(AMOUNT_MESSAGE));
            verifyNoInteractions(expenseAccessService);
        }

        @Test
        void exactShareWithMoreThanTwoDecimalsIs400() throws Exception {
            // 3.333 + 3.333 + 3.334 = 10.000 would pass the total check, then be stored as
            // 3.33 + 3.33 + 3.33 = 9.99; it must be rejected instead
            String json = """
                    {
                      "groupId": "%s", "description": "Taxi", "amount": 10.00,
                      "expenseDate": "2026-11-30", "paidBy": "%s", "splitType": "EXACT",
                      "shares": [
                        {"userId": "%s", "amount": 3.333},
                        {"userId": "%s", "amount": 3.333},
                        {"userId": "%s", "amount": 3.334}
                      ]
                    }
                    """.formatted(GROUP_ID, ALICE, ALICE, BOB, CAROL);

            mockMvc.perform(post(BASE_URL).contentType(MediaType.APPLICATION_JSON).content(json))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$['shares[0].amount']").value(AMOUNT_MESSAGE));
            verifyNoInteractions(expenseAccessService);
        }

        @Test
        void percentageWithMoreThanTwoDecimalsIs400() throws Exception {
            String json = PERCENTAGE_REQUEST_JSON
                    .replace("\"percentage\": 25}", "\"percentage\": 25.005}")
                    .replace("\"percentage\": 75}", "\"percentage\": 74.995}");

            mockMvc.perform(post(BASE_URL).contentType(MediaType.APPLICATION_JSON).content(json))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$['shares[0].percentage']")
                            .value("must have at most 3 whole digits and 2 decimal places"));
            verifyNoInteractions(expenseAccessService);
        }

        @Test
        void twoDecimalPercentagesAreAccepted() throws Exception {
            String json = PERCENTAGE_REQUEST_JSON
                    .replace("\"percentage\": 25}", "\"percentage\": 33.33}")
                    .replace("\"percentage\": 75}", "\"percentage\": 66.67}");
            when(expenseAccessService.createExpense(any(ExpenseRequest.class), testCaller()))
                    .thenReturn(dinnerResponse());

            mockMvc.perform(post(BASE_URL).contentType(MediaType.APPLICATION_JSON).content(json))
                    .andExpect(status().isCreated());
        }
    }

    // ---------- error responses ----------

    @Nested
    class ErrorResponses {

        @Test
        void groupNotAccessibleIs404() throws Exception {
            when(expenseAccessService.createExpense(any(ExpenseRequest.class), testCaller()))
                    .thenThrow(new GroupNotAccessibleException());

            mockMvc.perform(post(BASE_URL).contentType(MediaType.APPLICATION_JSON).content(EQUAL_REQUEST_JSON))
                    .andExpect(status().isNotFound())
                    // same body shape as the existing 404 handlers: exactly status, error, message
                    .andExpect(jsonPath("$.*", hasSize(3)))
                    .andExpect(jsonPath("$.status").value(404))
                    .andExpect(jsonPath("$.error").value("Not Found"))
                    .andExpect(jsonPath("$.message").value("Group not found"));
        }

        @Test
        void missingExpenseIs404() throws Exception {
            when(expenseAccessService.getExpenseById(eq(EXPENSE_ID), testCaller()))
                    .thenThrow(new ExpenseNotFoundException("Expense not found"));

            mockMvc.perform(get(BASE_URL + "/{id}", EXPENSE_ID))
                    .andExpect(status().isNotFound())
                    .andExpect(jsonPath("$.message").value("Expense not found"));
        }

        @Test
        void notPermittedIs403() throws Exception {
            org.mockito.Mockito.doThrow(new OperationNotPermittedException(
                            "Only the expense creator or the group owner can change this expense"))
                    .when(expenseAccessService).deleteExpense(eq(EXPENSE_ID), testCaller());

            mockMvc.perform(delete(BASE_URL + "/{id}", EXPENSE_ID))
                    .andExpect(status().isForbidden())
                    .andExpect(jsonPath("$.*", hasSize(3)))
                    .andExpect(jsonPath("$.status").value(403))
                    .andExpect(jsonPath("$.error").value("Forbidden"))
                    .andExpect(jsonPath("$.message")
                            .value("Only the expense creator or the group owner can change this expense"));
        }

        @Test
        void groupServiceDownIs503WithoutDetails() throws Exception {
            when(expenseAccessService.createExpense(any(ExpenseRequest.class), testCaller()))
                    .thenThrow(new GroupServiceUnavailableException(
                            new java.net.ConnectException("group-service:8082 refused")));

            mockMvc.perform(post(BASE_URL).contentType(MediaType.APPLICATION_JSON).content(EQUAL_REQUEST_JSON))
                    .andExpect(status().isServiceUnavailable())
                    .andExpect(jsonPath("$.*", hasSize(3)))
                    .andExpect(jsonPath("$.status").value(503))
                    .andExpect(jsonPath("$.error").value("Service Unavailable"))
                    .andExpect(jsonPath("$.message").value("Group service unavailable"))
                    .andExpect(content().string(org.hamcrest.Matchers.not(
                            org.hamcrest.Matchers.containsString("8082"))));
        }

        @Test
        void recordChangedIs409() throws Exception {
            when(expenseAccessService.updateExpense(eq(EXPENSE_ID), any(ExpenseRequest.class), testCaller()))
                    .thenThrow(new RecordChangedException());

            mockMvc.perform(put(BASE_URL + "/{id}", EXPENSE_ID)
                            .contentType(MediaType.APPLICATION_JSON).content(EQUAL_REQUEST_JSON))
                    .andExpect(status().isConflict())
                    .andExpect(jsonPath("$.*", hasSize(3)))
                    .andExpect(jsonPath("$.status").value(409))
                    .andExpect(jsonPath("$.error").value("Conflict"));
        }

        @Test
        void businessRuleViolationIs400() throws Exception {
            when(expenseAccessService.getSimplifiedDebts(eq(GROUP_ID), testCaller()))
                    .thenThrow(new IllegalArgumentException("Total group balances must equal zero"));

            mockMvc.perform(get(BASE_URL + "/group/{groupId}/debts", GROUP_ID))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.message").value("Total group balances must equal zero"));
        }
    }
}
