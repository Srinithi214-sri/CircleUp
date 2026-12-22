package com.circleup.expense_service.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.hasSize;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.http.MediaType;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import com.circleup.expense_service.client.GroupAccess;
import com.circleup.expense_service.client.GroupNotifier;
import com.circleup.expense_service.dto.DebtResponse;
import com.circleup.expense_service.exception.GroupServiceUnavailableException;
import com.circleup.expense_service.exception.NotGroupMemberException;
import com.circleup.expense_service.dto.ExpenseRequest;
import com.circleup.expense_service.dto.ExpenseResponse;
import com.circleup.expense_service.dto.ExpenseShareResponse;
import com.circleup.expense_service.enums.SplitType;
import com.circleup.expense_service.service.BalanceService;
import com.circleup.expense_service.service.ExpenseService;
import com.circleup.expense_service.security.AuthenticatedRequests;
import com.circleup.expense_service.security.TestJwt;

@WebMvcTest(ExpenseController.class)
// Real security config; every request carries a valid test JWT (see AuthenticatedRequests)
@Import(AuthenticatedRequests.class)
class ExpenseControllerTest {

    private static final String BASE_URL = "/api/expenses";
    private static final String GROUP_ID = "group-1";
    private static final String EXPENSE_ID = "expense-1";
    private static final LocalDateTime CREATED_AT = LocalDateTime.of(2026, 12, 1, 18, 30, 15);

    private static final String EQUAL_REQUEST_JSON = """
            {
              "groupId": "group-1",
              "description": "Dinner",
              "amount": 90.00,
              "paidBy": "alice",
              "splitType": "EQUAL",
              "shares": [
                {"userId": "alice"},
                {"userId": "bob"},
                {"userId": "carol"}
              ]
            }
            """;

    @DynamicPropertySource
    static void jwtPublicKey(DynamicPropertyRegistry registry) {
        TestJwt.registerPublicKey(registry);
    }

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private ExpenseService expenseService;

    @MockitoBean
    private BalanceService balanceService;

    // Stand-ins for the gRPC calls to group-service and notification-service: they let everyone in
    // unless a test says otherwise. GroupAccessTest tests the real checks.
    @MockitoBean
    private GroupAccess groupAccess;

    @MockitoBean
    private GroupNotifier groupNotifier;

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
        response.setPaidBy(paidBy);
        response.setSplitType(splitType);
        response.setCreatedAt(createdAt);
        response.setShares(shares);
        return response;
    }

    private static ExpenseResponse dinnerResponse() {
        return expenseResponse(EXPENSE_ID, "Dinner", "90.00", "alice", SplitType.EQUAL, CREATED_AT,
                List.of(
                        shareResponse("alice", "30.00", null),
                        shareResponse("bob", "30.00", null),
                        shareResponse("carol", "30.00", null)));
    }

    private static DebtResponse debt(String debtor, String creditor, String amount) {
        DebtResponse debt = new DebtResponse();
        debt.setGroupId(GROUP_ID);
        debt.setDebtorId(debtor);
        debt.setCreditorId(creditor);
        debt.setAmount(bd(amount));
        return debt;
    }

    // ---------- POST /api/expenses ----------

    @Test
    void createExpenseReturns201WithResponseBody() throws Exception {
        when(expenseService.createExpense(any(ExpenseRequest.class))).thenReturn(dinnerResponse());

        mockMvc.perform(post(BASE_URL)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(EQUAL_REQUEST_JSON))
                .andExpect(status().isCreated())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andExpect(jsonPath("$.expenseId").value(EXPENSE_ID))
                .andExpect(jsonPath("$.groupId").value(GROUP_ID))
                .andExpect(jsonPath("$.description").value("Dinner"))
                .andExpect(jsonPath("$.amount").value(90.00))
                .andExpect(jsonPath("$.paidBy").value("alice"))
                .andExpect(jsonPath("$.splitType").value("EQUAL"))
                .andExpect(jsonPath("$.createdAt").value("2026-12-01T18:30:15"))
                .andExpect(jsonPath("$.shares", hasSize(3)))
                .andExpect(jsonPath("$.shares[0].userId").value("alice"))
                .andExpect(jsonPath("$.shares[0].amount").value(30.00))
                .andExpect(jsonPath("$.shares[2].userId").value("carol"))
                // DTO only: no back-reference to the parent expense
                .andExpect(jsonPath("$.shares[0].expense").doesNotExist())
                .andExpect(jsonPath("$.shares[0].id").doesNotExist());

        ArgumentCaptor<ExpenseRequest> captor = ArgumentCaptor.forClass(ExpenseRequest.class);
        verify(expenseService).createExpense(captor.capture());
        ExpenseRequest sent = captor.getValue();

        assertThat(sent.getGroupId()).isEqualTo(GROUP_ID);
        assertThat(sent.getDescription()).isEqualTo("Dinner");
        assertThat(sent.getAmount()).isEqualByComparingTo("90.00");
        assertThat(sent.getPaidBy()).isEqualTo("alice");
        assertThat(sent.getSplitType()).isEqualTo(SplitType.EQUAL);
        assertThat(sent.getShares()).extracting("userId").containsExactly("alice", "bob", "carol");
        verifyNoMoreInteractions(expenseService, balanceService);
    }

    @Test
    void createExpenseChecksEveryoneInvolvedAndNotifiesTheGroup() throws Exception {
        when(expenseService.createExpense(any(ExpenseRequest.class))).thenReturn(dinnerResponse());

        mockMvc.perform(post(BASE_URL).contentType(MediaType.APPLICATION_JSON).content(EQUAL_REQUEST_JSON))
                .andExpect(status().isCreated());

        // Who paid, then everyone sharing the cost
        verify(groupAccess).requireMembers(GROUP_ID, List.of("alice", "alice", "bob", "carol"));
        verify(groupNotifier).notifyGroup(GROUP_ID, TestJwt.NAME + " added an expense: Dinner (90.00)", EXPENSE_ID);
    }

    @Test
    void createExpenseReturns403ForNonMembersAndSavesNothing() throws Exception {
        doThrow(new NotGroupMemberException(GROUP_ID)).when(groupAccess).requireMembers(eq(GROUP_ID), anyList());

        mockMvc.perform(post(BASE_URL).contentType(MediaType.APPLICATION_JSON).content(EQUAL_REQUEST_JSON))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.message").value("You are not a member of group " + GROUP_ID));

        verifyNoInteractions(expenseService, groupNotifier);
    }

    @Test
    void createExpenseReturns400WhenSomeoneInvolvedIsNotInTheGroup() throws Exception {
        doThrow(new IllegalArgumentException("carol is not a member of group " + GROUP_ID))
                .when(groupAccess).requireMembers(eq(GROUP_ID), anyList());

        mockMvc.perform(post(BASE_URL).contentType(MediaType.APPLICATION_JSON).content(EQUAL_REQUEST_JSON))
                .andExpect(status().isBadRequest());

        verifyNoInteractions(expenseService, groupNotifier);
    }

    @Test
    void returns503WhenGroupServiceCannotBeAsked() throws Exception {
        doThrow(new GroupServiceUnavailableException(new RuntimeException("down")))
                .when(groupAccess).requireMembers(eq(GROUP_ID), anyList());

        mockMvc.perform(post(BASE_URL).contentType(MediaType.APPLICATION_JSON).content(EQUAL_REQUEST_JSON))
                .andExpect(status().isServiceUnavailable());

        verifyNoInteractions(expenseService);
    }

    @Test
    void createPercentageExpenseReturnsShareAmountsAndPercentages() throws Exception {
        String json = """
                {
                  "groupId": "group-1",
                  "description": "Groceries",
                  "amount": 80.00,
                  "paidBy": "carol",
                  "splitType": "PERCENTAGE",
                  "shares": [
                    {"userId": "alice", "percentage": 25},
                    {"userId": "carol", "percentage": 75}
                  ]
                }
                """;
        when(expenseService.createExpense(any(ExpenseRequest.class))).thenReturn(
                expenseResponse(EXPENSE_ID, "Groceries", "80.00", "carol", SplitType.PERCENTAGE, CREATED_AT,
                        List.of(
                                shareResponse("alice", "20.00", "25"),
                                shareResponse("carol", "60.00", "75"))));

        mockMvc.perform(post(BASE_URL).contentType(MediaType.APPLICATION_JSON).content(json))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.splitType").value("PERCENTAGE"))
                .andExpect(jsonPath("$.shares[0].amount").value(20.00))
                .andExpect(jsonPath("$.shares[0].percentage").value(25))
                .andExpect(jsonPath("$.shares[1].amount").value(60.00))
                .andExpect(jsonPath("$.shares[1].percentage").value(75));

        ArgumentCaptor<ExpenseRequest> captor = ArgumentCaptor.forClass(ExpenseRequest.class);
        verify(expenseService).createExpense(captor.capture());
        assertThat(captor.getValue().getShares())
                .extracting("percentage")
                .containsExactly(bd("25"), bd("75"));
    }

    // ---------- GET /api/expenses/{id} ----------

    @Test
    void getExpenseByIdReturns200() throws Exception {
        when(expenseService.getExpenseById(EXPENSE_ID)).thenReturn(dinnerResponse());

        mockMvc.perform(get(BASE_URL + "/{id}", EXPENSE_ID))
                .andExpect(status().isOk())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andExpect(jsonPath("$.expenseId").value(EXPENSE_ID))
                .andExpect(jsonPath("$.description").value("Dinner"))
                .andExpect(jsonPath("$.createdAt").value("2026-12-01T18:30:15"))
                .andExpect(jsonPath("$.shares", hasSize(3)));

        verify(expenseService).getExpenseById(EXPENSE_ID);
        verify(groupAccess).requireMember(GROUP_ID);
        verifyNoMoreInteractions(expenseService, balanceService);
    }

    @Test
    void getExpenseByIdReturns403ForNonMembers() throws Exception {
        when(expenseService.getExpenseById(EXPENSE_ID)).thenReturn(dinnerResponse());
        doThrow(new NotGroupMemberException(GROUP_ID)).when(groupAccess).requireMember(GROUP_ID);

        mockMvc.perform(get(BASE_URL + "/{id}", EXPENSE_ID))
                .andExpect(status().isForbidden());
    }

    // ---------- GET /api/expenses?groupId&page&size ----------

    @Test
    void listingExpensesNeedsAGroupId() throws Exception {
        mockMvc.perform(get(BASE_URL))
                .andExpect(status().isBadRequest());

        verifyNoInteractions(expenseService, groupAccess);
    }

    @Test
    void getGroupExpensesReturns200WithPaginationData() throws Exception {
        Pageable expectedPageable = PageRequest.of(1, 2, Sort.by(Sort.Direction.DESC, "createdAt"));
        ExpenseResponse newer = expenseResponse("expense-3", "Hotel", "200.00", "bob", SplitType.EXACT,
                LocalDateTime.of(2026, 12, 3, 10, 0), List.of(shareResponse("bob", "200.00", null)));
        ExpenseResponse older = expenseResponse("expense-2", "Taxi", "20.00", "alice", SplitType.EXACT,
                LocalDateTime.of(2026, 12, 2, 10, 0), List.of(shareResponse("alice", "20.00", null)));

        when(expenseService.getGroupExpenses(eq(GROUP_ID), any(Pageable.class)))
                .thenReturn(new PageImpl<>(List.of(newer, older), expectedPageable, 5));

        mockMvc.perform(get(BASE_URL).param("groupId", GROUP_ID).param("page", "1").param("size", "2"))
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
        verify(expenseService).getGroupExpenses(eq(GROUP_ID), captor.capture());
        assertThat(captor.getValue()).isEqualTo(expectedPageable);
        verify(groupAccess).requireMember(GROUP_ID);
        verifyNoMoreInteractions(expenseService, balanceService);
    }

    @Test
    void getGroupExpensesUsesDefaultPagination() throws Exception {
        Pageable defaultPageable = PageRequest.of(0, 10, Sort.by(Sort.Direction.DESC, "createdAt"));
        when(expenseService.getGroupExpenses(eq(GROUP_ID), any(Pageable.class)))
                .thenReturn(new PageImpl<>(List.of(dinnerResponse()), defaultPageable, 1));

        mockMvc.perform(get(BASE_URL).param("groupId", GROUP_ID))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content", hasSize(1)))
                .andExpect(jsonPath("$.totalElements").value(1))
                .andExpect(jsonPath("$.number").value(0))
                .andExpect(jsonPath("$.size").value(10));

        verify(expenseService).getGroupExpenses(eq(GROUP_ID), eq(defaultPageable));
    }

    @Test
    void getGroupExpensesReturns403ForNonMembers() throws Exception {
        doThrow(new NotGroupMemberException(GROUP_ID)).when(groupAccess).requireMember(GROUP_ID);

        mockMvc.perform(get(BASE_URL).param("groupId", GROUP_ID))
                .andExpect(status().isForbidden());

        verifyNoInteractions(expenseService);
    }

    // ---------- PUT /api/expenses/{id} ----------

    @Test
    void updateExpenseReturns200() throws Exception {
        String json = """
                {
                  "groupId": "group-1",
                  "description": "Dinner + dessert",
                  "amount": 120.00,
                  "paidBy": "bob",
                  "splitType": "EXACT",
                  "shares": [
                    {"userId": "alice", "amount": 70.00},
                    {"userId": "bob", "amount": 50.00}
                  ]
                }
                """;
        when(expenseService.getExpenseById(EXPENSE_ID)).thenReturn(dinnerResponse());
        when(expenseService.updateExpense(eq(EXPENSE_ID), any(ExpenseRequest.class))).thenReturn(
                expenseResponse(EXPENSE_ID, "Dinner + dessert", "120.00", "bob", SplitType.EXACT, CREATED_AT,
                        List.of(
                                shareResponse("alice", "70.00", null),
                                shareResponse("bob", "50.00", null))));

        mockMvc.perform(put(BASE_URL + "/{id}", EXPENSE_ID)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.expenseId").value(EXPENSE_ID))
                .andExpect(jsonPath("$.description").value("Dinner + dessert"))
                .andExpect(jsonPath("$.amount").value(120.00))
                .andExpect(jsonPath("$.paidBy").value("bob"))
                .andExpect(jsonPath("$.splitType").value("EXACT"))
                .andExpect(jsonPath("$.createdAt").value("2026-12-01T18:30:15"))
                .andExpect(jsonPath("$.shares", hasSize(2)))
                .andExpect(jsonPath("$.shares[0].amount").value(70.00))
                .andExpect(jsonPath("$.shares[1].amount").value(50.00));

        ArgumentCaptor<ExpenseRequest> captor = ArgumentCaptor.forClass(ExpenseRequest.class);
        verify(expenseService).updateExpense(eq(EXPENSE_ID), captor.capture());
        assertThat(captor.getValue().getDescription()).isEqualTo("Dinner + dessert");
        assertThat(captor.getValue().getShares())
                .extracting("userId", "amount")
                .containsExactly(
                        org.assertj.core.groups.Tuple.tuple("alice", bd("70.00")),
                        org.assertj.core.groups.Tuple.tuple("bob", bd("50.00")));
        // Same group as before, so one check covers the user, who paid and who shares the cost
        verify(groupAccess).requireMembers(GROUP_ID, List.of("bob", "alice", "bob"));
        verify(expenseService).getExpenseById(EXPENSE_ID);
        verifyNoMoreInteractions(expenseService, balanceService, groupAccess);
    }

    @Test
    void movingAnExpenseToAnotherGroupNeedsMembershipOfBoth() throws Exception {
        when(expenseService.getExpenseById(EXPENSE_ID)).thenReturn(dinnerResponse());

        mockMvc.perform(put(BASE_URL + "/{id}", EXPENSE_ID)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(EQUAL_REQUEST_JSON.replace("group-1", "group-2")))
                .andExpect(status().isOk());

        verify(groupAccess).requireMember(GROUP_ID);
        verify(groupAccess).requireMembers("group-2", List.of("alice", "alice", "bob", "carol"));
    }

    // ---------- DELETE /api/expenses/{id} ----------

    @Test
    void deleteExpenseReturns204WithEmptyBody() throws Exception {
        when(expenseService.getExpenseById(EXPENSE_ID)).thenReturn(dinnerResponse());

        mockMvc.perform(delete(BASE_URL + "/{id}", EXPENSE_ID))
                .andExpect(status().isNoContent())
                .andExpect(content().string(""));

        verify(groupAccess).requireMember(GROUP_ID);
        verify(expenseService).getExpenseById(EXPENSE_ID);
        verify(expenseService).deleteExpense(EXPENSE_ID);
        verifyNoMoreInteractions(expenseService, balanceService);
    }

    @Test
    void deleteExpenseReturns403ForNonMembersAndDeletesNothing() throws Exception {
        when(expenseService.getExpenseById(EXPENSE_ID)).thenReturn(dinnerResponse());
        doThrow(new NotGroupMemberException(GROUP_ID)).when(groupAccess).requireMember(GROUP_ID);

        mockMvc.perform(delete(BASE_URL + "/{id}", EXPENSE_ID))
                .andExpect(status().isForbidden());

        verify(expenseService, never()).deleteExpense(any());
    }

    // ---------- GET /api/expenses/group/{groupId}/debts ----------

    @Test
    void getGroupDebtsReturns200WithDebtResponses() throws Exception {
        when(balanceService.getSimplifiedDebts(GROUP_ID)).thenReturn(List.of(
                debt("alice", "carol", "50.00"),
                debt("bob", "carol", "55.25")));

        mockMvc.perform(get(BASE_URL + "/group/{groupId}/debts", GROUP_ID))
                .andExpect(status().isOk())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andExpect(jsonPath("$", hasSize(2)))
                .andExpect(jsonPath("$[0].groupId").value(GROUP_ID))
                .andExpect(jsonPath("$[0].debtorId").value("alice"))
                .andExpect(jsonPath("$[0].creditorId").value("carol"))
                .andExpect(jsonPath("$[0].amount").value(50.00))
                .andExpect(jsonPath("$[1].debtorId").value("bob"))
                .andExpect(jsonPath("$[1].creditorId").value("carol"))
                .andExpect(jsonPath("$[1].amount").value(55.25));

        verify(balanceService).getSimplifiedDebts(GROUP_ID);
        verify(groupAccess).requireMember(GROUP_ID);
        verifyNoMoreInteractions(expenseService, balanceService);
    }

    @Test
    void getGroupDebtsReturns403ForNonMembers() throws Exception {
        doThrow(new NotGroupMemberException(GROUP_ID)).when(groupAccess).requireMember(GROUP_ID);

        mockMvc.perform(get(BASE_URL + "/group/{groupId}/debts", GROUP_ID))
                .andExpect(status().isForbidden());

        verifyNoInteractions(balanceService);
    }

    @Test
    void getGroupDebtsReturnsEmptyArrayWhenSettled() throws Exception {
        when(balanceService.getSimplifiedDebts(GROUP_ID)).thenReturn(List.of());

        mockMvc.perform(get(BASE_URL + "/group/{groupId}/debts", GROUP_ID))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(0)));
    }
}
