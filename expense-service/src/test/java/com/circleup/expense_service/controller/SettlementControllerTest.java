package com.circleup.expense_service.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.hasSize;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;

import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import com.circleup.expense_service.dto.SettlementRequest;
import com.circleup.expense_service.dto.SettlementResponse;
import com.circleup.expense_service.enums.SettlementStatus;
import com.circleup.expense_service.exception.GroupNotAccessibleException;
import com.circleup.expense_service.exception.GroupServiceUnavailableException;
import com.circleup.expense_service.exception.IdempotencyKeyReusedException;
import com.circleup.expense_service.exception.OperationNotPermittedException;
import com.circleup.expense_service.exception.SettlementNotFoundException;
import com.circleup.expense_service.exception.SettlementStateConflictException;
import com.circleup.expense_service.security.AuthenticatedRequests;
import com.circleup.expense_service.security.Caller;
import com.circleup.expense_service.security.TestJwt;
import com.circleup.expense_service.service.RecordedSettlement;
import com.circleup.expense_service.service.SettlementAccessService;

@WebMvcTest(SettlementController.class)
// Real security config; every request carries a valid test JWT (see AuthenticatedRequests)
@Import(AuthenticatedRequests.class)
class SettlementControllerTest {

    private static final String BASE_URL = "/api/settlements";
    private static final String GROUP_ID = "0b6f3a52-1d2e-4c3b-8a9f-1e2d3c4b5a69";
    private static final String ALICE = "1c7a4b63-2e3f-4d4c-9b0a-2f3e4d5c6b7a";
    private static final String BOB = "2d8b5c74-3f40-4e5d-8c1b-3a4f5e6d7c8b";
    private static final String CAROL = "3e9c6d85-4051-4f6e-9d2c-4b5a6f7e8d9c";
    private static final String DAVE = "4fad7e96-5162-4a7f-8e3d-5c6b7a8f9e0d";
    private static final String SETTLEMENT_ID = "settlement-1";
    private static final LocalDateTime CREATED_AT = LocalDateTime.of(2026, 12, 5, 14, 20, 30);

    private static final String CREATE_JSON = """
            {
              "groupId": "%s",
              "paidBy": "%s",
              "paidTo": "%s",
              "amount": 45.50
            }
            """.formatted(GROUP_ID, BOB, ALICE);

    /** Default paging of the history endpoint: page 0 of 10, newest first, ties by ID. */
    private static final Pageable DEFAULT_HISTORY_PAGE = PageRequest.of(0, 10,
            Sort.by(Sort.Order.desc("createdAt"), Sort.Order.asc("settlementId")));

    @DynamicPropertySource
    static void jwtPublicKey(DynamicPropertyRegistry registry) {
        TestJwt.registerPublicKey(registry);
    }

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private SettlementAccessService settlementAccessService;

    // ---------- helpers ----------

    private static SettlementResponse response(
            String settlementId, String paidBy, String paidTo, String amount,
            SettlementStatus status, LocalDateTime createdAt) {

        SettlementResponse response = new SettlementResponse();
        response.setSettlementId(settlementId);
        response.setGroupId(GROUP_ID);
        response.setPaidBy(paidBy);
        response.setPaidTo(paidTo);
        response.setAmount(new BigDecimal(amount));
        response.setStatus(status);
        response.setCreatedAt(createdAt);
        return response;
    }

    private static Caller anyCaller() {
        return any(Caller.class);
    }

    // ---------- POST /api/settlements ----------

    @Test
    void createSettlementReturns201WithPendingSettlement() throws Exception {
        when(settlementAccessService.createSettlement(any(SettlementRequest.class), anyCaller())).thenReturn(
                response(SETTLEMENT_ID, BOB, ALICE, "45.50", SettlementStatus.PENDING, CREATED_AT));

        mockMvc.perform(post(BASE_URL).contentType(MediaType.APPLICATION_JSON).content(CREATE_JSON))
                .andExpect(status().isCreated())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andExpect(jsonPath("$.settlementId").value(SETTLEMENT_ID))
                .andExpect(jsonPath("$.groupId").value(GROUP_ID))
                .andExpect(jsonPath("$.paidBy").value(BOB))
                .andExpect(jsonPath("$.paidTo").value(ALICE))
                .andExpect(jsonPath("$.amount").value(45.50))
                .andExpect(jsonPath("$.status").value("PENDING"))
                .andExpect(jsonPath("$.createdAt").value("2026-12-05T14:20:30"));

        ArgumentCaptor<SettlementRequest> captor = ArgumentCaptor.forClass(SettlementRequest.class);
        verify(settlementAccessService).createSettlement(captor.capture(), anyCaller());
        SettlementRequest sent = captor.getValue();

        assertThat(sent.getGroupId()).isEqualTo(GROUP_ID);
        assertThat(sent.getPaidBy()).isEqualTo(BOB);
        assertThat(sent.getPaidTo()).isEqualTo(ALICE);
        assertThat(sent.getAmount()).isEqualByComparingTo("45.50");
        verifyNoMoreInteractions(settlementAccessService);
    }

    // ---------- GET /api/settlements/{id} ----------

    @Test
    void getSettlementByIdReturns200() throws Exception {
        when(settlementAccessService.getSettlementById(eq(SETTLEMENT_ID), any(Caller.class))).thenReturn(
                response(SETTLEMENT_ID, BOB, ALICE, "30.00", SettlementStatus.COMPLETED, CREATED_AT));

        mockMvc.perform(get(BASE_URL + "/{id}", SETTLEMENT_ID))
                .andExpect(status().isOk())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andExpect(jsonPath("$.settlementId").value(SETTLEMENT_ID))
                .andExpect(jsonPath("$.groupId").value(GROUP_ID))
                .andExpect(jsonPath("$.paidBy").value(BOB))
                .andExpect(jsonPath("$.paidTo").value(ALICE))
                .andExpect(jsonPath("$.amount").value(30.00))
                .andExpect(jsonPath("$.status").value("COMPLETED"))
                .andExpect(jsonPath("$.createdAt").value("2026-12-05T14:20:30"));

        verify(settlementAccessService).getSettlementById(eq(SETTLEMENT_ID), any(Caller.class));
        verifyNoMoreInteractions(settlementAccessService);
    }

    // ---------- GET /api/settlements/group/{groupId}?page&size ----------

    @Nested
    class GroupHistory {

        @Test
        void returns200WithPaginationData() throws Exception {
            Pageable expectedPageable = PageRequest.of(1, 3,
                    Sort.by(Sort.Order.desc("createdAt"), Sort.Order.asc("settlementId")));
            when(settlementAccessService.getGroupSettlements(eq(GROUP_ID), any(Pageable.class), any(Caller.class)))
                    .thenReturn(new PageImpl<>(List.of(
                            response("s-3", DAVE, BOB, "5.25", SettlementStatus.CANCELLED,
                                    LocalDateTime.of(2026, 12, 3, 9, 0)),
                            response("s-2", CAROL, ALICE, "20.00", SettlementStatus.COMPLETED,
                                    LocalDateTime.of(2026, 12, 2, 9, 0)),
                            response("s-1", BOB, ALICE, "10.00", SettlementStatus.PENDING,
                                    LocalDateTime.of(2026, 12, 1, 9, 0))),
                            expectedPageable, 7));

            mockMvc.perform(get(BASE_URL + "/group/{groupId}", GROUP_ID).param("page", "1").param("size", "3"))
                    .andExpect(status().isOk())
                    .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                    .andExpect(jsonPath("$.content", hasSize(3)))
                    // existing CANCELLED records are still shown
                    .andExpect(jsonPath("$.content[0].settlementId").value("s-3"))
                    .andExpect(jsonPath("$.content[0].amount").value(5.25))
                    .andExpect(jsonPath("$.content[0].status").value("CANCELLED"))
                    .andExpect(jsonPath("$.content[0].createdAt").value("2026-12-03T09:00:00"))
                    .andExpect(jsonPath("$.content[1].paidBy").value(CAROL))
                    .andExpect(jsonPath("$.content[1].status").value("COMPLETED"))
                    .andExpect(jsonPath("$.content[2].status").value("PENDING"))
                    .andExpect(jsonPath("$.totalElements").value(7))
                    .andExpect(jsonPath("$.totalPages").value(3))
                    .andExpect(jsonPath("$.number").value(1))
                    .andExpect(jsonPath("$.size").value(3));

            ArgumentCaptor<Pageable> captor = ArgumentCaptor.forClass(Pageable.class);
            verify(settlementAccessService).getGroupSettlements(eq(GROUP_ID), captor.capture(), any(Caller.class));
            assertThat(captor.getValue()).isEqualTo(expectedPageable);
            verifyNoMoreInteractions(settlementAccessService);
        }

        @Test
        void usesDefaultPaginationAndReturnsAnEmptyPage() throws Exception {
            when(settlementAccessService.getGroupSettlements(eq(GROUP_ID), any(Pageable.class), any(Caller.class)))
                    .thenReturn(new PageImpl<>(List.of(), DEFAULT_HISTORY_PAGE, 0));

            mockMvc.perform(get(BASE_URL + "/group/{groupId}", GROUP_ID))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.content", hasSize(0)))
                    .andExpect(jsonPath("$.totalElements").value(0));

            verify(settlementAccessService).getGroupSettlements(eq(GROUP_ID), eq(DEFAULT_HISTORY_PAGE), any(Caller.class));
        }

        @ParameterizedTest
        @CsvSource({"-1, 10", "0, 0", "0, 101"})
        void invalidPagingIsRejected(String page, String size) throws Exception {
            mockMvc.perform(get(BASE_URL + "/group/{groupId}", GROUP_ID).param("page", page).param("size", size))
                    .andExpect(status().isBadRequest());

            verifyNoInteractions(settlementAccessService);
        }
    }

    @Test
    void theOldListOfAllSettlementsIsGone() throws Exception {
        // replaced by the group history above (decision D1)
        mockMvc.perform(get(BASE_URL))
                .andExpect(status().isMethodNotAllowed());

        verifyNoInteractions(settlementAccessService);
    }

    // ---------- PATCH /api/settlements/{id}/status ----------

    // Older clients send COMPLETED; the controller passes it on and the access service treats it as SETTLED
    @Test
    void updateSettlementStatusToCompletedReturns200() throws Exception {
        when(settlementAccessService.updateSettlementStatus(eq(SETTLEMENT_ID), eq(SettlementStatus.COMPLETED), any(Caller.class)))
                .thenReturn(response(SETTLEMENT_ID, BOB, ALICE, "40.00",
                        SettlementStatus.SETTLED, CREATED_AT));

        mockMvc.perform(patch(BASE_URL + "/{id}/status", SETTLEMENT_ID)
                        .param("status", "COMPLETED"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.settlementId").value(SETTLEMENT_ID))
                .andExpect(jsonPath("$.status").value("SETTLED"))
                .andExpect(jsonPath("$.amount").value(40.00))
                .andExpect(jsonPath("$.createdAt").value("2026-12-05T14:20:30"));

        verify(settlementAccessService).updateSettlementStatus(
                eq(SETTLEMENT_ID), eq(SettlementStatus.COMPLETED), any(Caller.class));
        verifyNoMoreInteractions(settlementAccessService);
    }

    @ParameterizedTest
    @ValueSource(strings = {"CLAIMED", "SETTLED", "CANCELLED"})
    void updateSettlementStatusPassesTheNewStatusesOn(String status) throws Exception {
        SettlementStatus target = SettlementStatus.valueOf(status);
        when(settlementAccessService.updateSettlementStatus(eq(SETTLEMENT_ID), eq(target), any(Caller.class)))
                .thenReturn(response(SETTLEMENT_ID, BOB, ALICE, "40.00", target, CREATED_AT));

        mockMvc.perform(patch(BASE_URL + "/{id}/status", SETTLEMENT_ID).param("status", status))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value(status));

        verify(settlementAccessService).updateSettlementStatus(eq(SETTLEMENT_ID), eq(target), any(Caller.class));
        verifyNoMoreInteractions(settlementAccessService);
    }

    // ---------- POST /api/settlements/{id}/claim, /confirm and /cancel ----------

    @Test
    void claimReturns200WithTheClaimedPayment() throws Exception {
        when(settlementAccessService.claimPayment(eq(SETTLEMENT_ID), any(Caller.class)))
                .thenReturn(response(SETTLEMENT_ID, BOB, ALICE, "40.00", SettlementStatus.CLAIMED, CREATED_AT));

        mockMvc.perform(post(BASE_URL + "/{id}/claim", SETTLEMENT_ID))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.settlementId").value(SETTLEMENT_ID))
                .andExpect(jsonPath("$.status").value("CLAIMED"));

        verify(settlementAccessService).claimPayment(eq(SETTLEMENT_ID), any(Caller.class));
        verifyNoMoreInteractions(settlementAccessService);
    }

    @Test
    void confirmReturns200WithTheSettledPayment() throws Exception {
        when(settlementAccessService.confirmPayment(eq(SETTLEMENT_ID), any(Caller.class)))
                .thenReturn(response(SETTLEMENT_ID, BOB, ALICE, "40.00", SettlementStatus.SETTLED, CREATED_AT));

        mockMvc.perform(post(BASE_URL + "/{id}/confirm", SETTLEMENT_ID))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("SETTLED"));

        verify(settlementAccessService).confirmPayment(eq(SETTLEMENT_ID), any(Caller.class));
        verifyNoMoreInteractions(settlementAccessService);
    }

    @Test
    void cancelReturns200WithTheCancelledPayment() throws Exception {
        when(settlementAccessService.cancelPayment(eq(SETTLEMENT_ID), any(Caller.class)))
                .thenReturn(response(SETTLEMENT_ID, BOB, ALICE, "40.00", SettlementStatus.CANCELLED, CREATED_AT));

        mockMvc.perform(post(BASE_URL + "/{id}/cancel", SETTLEMENT_ID))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("CANCELLED"));

        verify(settlementAccessService).cancelPayment(eq(SETTLEMENT_ID), any(Caller.class));
        verifyNoMoreInteractions(settlementAccessService);
    }

    @Test
    void lifecycleChangesAreMadeAsTheCaller() throws Exception {
        String token = TestJwt.validToken();

        for (String action : List.of("claim", "confirm", "cancel")) {
            mockMvc.perform(post(BASE_URL + "/{id}/" + action, SETTLEMENT_ID)
                            .header(HttpHeaders.AUTHORIZATION, TestJwt.bearer(token)))
                    .andExpect(status().isOk());
        }

        ArgumentCaptor<Caller> callers = ArgumentCaptor.forClass(Caller.class);
        verify(settlementAccessService).claimPayment(eq(SETTLEMENT_ID), callers.capture());
        verify(settlementAccessService).confirmPayment(eq(SETTLEMENT_ID), callers.capture());
        verify(settlementAccessService).cancelPayment(eq(SETTLEMENT_ID), callers.capture());
        assertThat(callers.getAllValues()).hasSize(3).allSatisfy(caller -> {
            assertThat(caller.userId()).isEqualTo(TestJwt.USER_ID);
            assertThat(caller.token()).isEqualTo(token);
        });
    }

    // ---------- DELETE /api/settlements/{id} ----------

    @Test
    void deletingASettlementIsNoLongerPossible() throws Exception {
        mockMvc.perform(delete(BASE_URL + "/{id}", SETTLEMENT_ID))
                .andExpect(status().isMethodNotAllowed());

        verifyNoInteractions(settlementAccessService);
    }

    // ---------- the caller ----------

    @Test
    void theCallersUserIdAndOriginalTokenArePassedOn() throws Exception {
        String token = TestJwt.validToken();

        mockMvc.perform(post(BASE_URL).contentType(MediaType.APPLICATION_JSON).content(CREATE_JSON)
                        .header(HttpHeaders.AUTHORIZATION, TestJwt.bearer(token)))
                .andExpect(status().isCreated());

        ArgumentCaptor<Caller> captor = ArgumentCaptor.forClass(Caller.class);
        verify(settlementAccessService).createSettlement(any(SettlementRequest.class), captor.capture());
        assertThat(captor.getValue().userId()).isEqualTo(TestJwt.USER_ID);
        assertThat(captor.getValue().token()).isEqualTo(token);
    }

    @Test
    void financialReadsAreMadeAsTheCaller() throws Exception {
        String token = TestJwt.validToken();
        when(settlementAccessService.getSettlementById(eq(SETTLEMENT_ID), any(Caller.class))).thenReturn(
                response(SETTLEMENT_ID, BOB, ALICE, "30.00", SettlementStatus.COMPLETED, CREATED_AT));
        when(settlementAccessService.getGroupSettlements(eq(GROUP_ID), any(Pageable.class), any(Caller.class)))
                .thenReturn(new PageImpl<>(List.of(), DEFAULT_HISTORY_PAGE, 0));

        mockMvc.perform(get(BASE_URL + "/{id}", SETTLEMENT_ID).header(HttpHeaders.AUTHORIZATION, TestJwt.bearer(token)))
                .andExpect(status().isOk());
        mockMvc.perform(get(BASE_URL + "/group/{groupId}", GROUP_ID).header(HttpHeaders.AUTHORIZATION, TestJwt.bearer(token)))
                .andExpect(status().isOk());

        ArgumentCaptor<Caller> callers = ArgumentCaptor.forClass(Caller.class);
        verify(settlementAccessService).getSettlementById(eq(SETTLEMENT_ID), callers.capture());
        verify(settlementAccessService).getGroupSettlements(eq(GROUP_ID), any(Pageable.class), callers.capture());
        assertThat(callers.getAllValues()).hasSize(2).allSatisfy(caller -> {
            assertThat(caller.userId()).isEqualTo(TestJwt.USER_ID);
            assertThat(caller.token()).isEqualTo(token);
        });
    }

    @Test
    void statusUpdateIsMadeAsTheCaller() throws Exception {
        String token = TestJwt.validToken();

        mockMvc.perform(patch(BASE_URL + "/{id}/status", SETTLEMENT_ID).param("status", "COMPLETED")
                        .header(HttpHeaders.AUTHORIZATION, TestJwt.bearer(token)))
                .andExpect(status().isOk());

        ArgumentCaptor<Caller> captor = ArgumentCaptor.forClass(Caller.class);
        verify(settlementAccessService).updateSettlementStatus(
                eq(SETTLEMENT_ID), eq(SettlementStatus.COMPLETED), captor.capture());
        assertThat(captor.getValue().userId()).isEqualTo(TestJwt.USER_ID);
        assertThat(captor.getValue().token()).isEqualTo(token);
    }

    @Test
    void nonMemberReadingGroupHistoryIs404() throws Exception {
        when(settlementAccessService.getGroupSettlements(eq(GROUP_ID), any(Pageable.class), any(Caller.class)))
                .thenThrow(new GroupNotAccessibleException());

        mockMvc.perform(get(BASE_URL + "/group/{groupId}", GROUP_ID))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.message").value("Group not found"));
    }

    // ---------- request validation ----------

    @Nested
    class UuidValidation {

        @ParameterizedTest
        @ValueSource(strings = {"groupId", "paidBy", "paidTo"})
        void nonUuidIdIs400(String field) throws Exception {
            String json = """
                    {"groupId": "%s", "paidBy": "%s", "paidTo": "%s", "amount": 10.00}
                    """.formatted(
                    field.equals("groupId") ? "group101" : GROUP_ID,
                    field.equals("paidBy") ? "user1" : BOB,
                    field.equals("paidTo") ? "user2" : ALICE);

            mockMvc.perform(post(BASE_URL).contentType(MediaType.APPLICATION_JSON).content(json))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$." + field).value("must be a valid UUID"));
            verifyNoInteractions(settlementAccessService);
        }

        @Test
        void samePayerAndReceiverIsStill400() throws Exception {
            String json = """
                    {"groupId": "%s", "paidBy": "%s", "paidTo": "%s", "amount": 10.00}
                    """.formatted(GROUP_ID, BOB, BOB);

            mockMvc.perform(post(BASE_URL).contentType(MediaType.APPLICATION_JSON).content(json))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.validPayment").value("Payer and receiver must be different"));
            verifyNoInteractions(settlementAccessService);
        }
    }

    @Nested
    class CentPrecisionValidation {

        @ParameterizedTest
        @ValueSource(strings = {"45.505", "0.001", "10.999"})
        void amountWithMoreThanTwoDecimalsIs400(String amount) throws Exception {
            String json = CREATE_JSON.replace("45.50", amount);

            mockMvc.perform(post(BASE_URL).contentType(MediaType.APPLICATION_JSON).content(json))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.amount").value("must have at most 10 whole digits and 2 decimal places"));
            verifyNoInteractions(settlementAccessService);
        }

        @ParameterizedTest
        @ValueSource(strings = {"45.5", "45.500", "0.01"})
        void amountWithUpToTwoMeaningfulDecimalsIsAccepted(String amount) throws Exception {
            String json = CREATE_JSON.replace("45.50", amount);
            when(settlementAccessService.createSettlement(any(SettlementRequest.class), anyCaller())).thenReturn(
                    response(SETTLEMENT_ID, BOB, ALICE, "45.50", SettlementStatus.PENDING, CREATED_AT));

            mockMvc.perform(post(BASE_URL).contentType(MediaType.APPLICATION_JSON).content(json))
                    .andExpect(status().isCreated());
        }
    }

    // ---------- Idempotency-Key ----------

    @Nested
    class IdempotencyKeyHeader {

        @Test
        void theKeyIsPassedOnAndTheFirstRequestIsAPlain201() throws Exception {
            when(settlementAccessService.recordSettlement(any(SettlementRequest.class), eq("key-1"), anyCaller()))
                    .thenReturn(new RecordedSettlement(
                            response(SETTLEMENT_ID, BOB, ALICE, "45.50", SettlementStatus.PENDING, CREATED_AT), false));

            mockMvc.perform(post(BASE_URL).contentType(MediaType.APPLICATION_JSON).content(CREATE_JSON)
                            .header("Idempotency-Key", "key-1"))
                    .andExpect(status().isCreated())
                    .andExpect(header().doesNotExist("Idempotent-Replayed"))
                    .andExpect(jsonPath("$.settlementId").value(SETTLEMENT_ID));

            verify(settlementAccessService).recordSettlement(any(SettlementRequest.class), eq("key-1"), anyCaller());
            verifyNoMoreInteractions(settlementAccessService);
        }

        @Test
        void aRetryGetsTheSamePaymentMarkedAsReplayed() throws Exception {
            when(settlementAccessService.recordSettlement(any(SettlementRequest.class), eq("key-1"), anyCaller()))
                    .thenReturn(new RecordedSettlement(
                            response(SETTLEMENT_ID, BOB, ALICE, "45.50", SettlementStatus.PENDING, CREATED_AT), true));

            mockMvc.perform(post(BASE_URL).contentType(MediaType.APPLICATION_JSON).content(CREATE_JSON)
                            .header("Idempotency-Key", "key-1"))
                    .andExpect(status().isCreated())
                    .andExpect(header().string("Idempotent-Replayed", "true"))
                    .andExpect(jsonPath("$.settlementId").value(SETTLEMENT_ID));
        }

        @Test
        void theSameKeyForADifferentPaymentIs422() throws Exception {
            when(settlementAccessService.recordSettlement(any(SettlementRequest.class), eq("key-1"), anyCaller()))
                    .thenThrow(new IdempotencyKeyReusedException());

            mockMvc.perform(post(BASE_URL).contentType(MediaType.APPLICATION_JSON).content(CREATE_JSON)
                            .header("Idempotency-Key", "key-1"))
                    .andExpect(status().is(422))
                    .andExpect(jsonPath("$.message").value(
                            "This Idempotency-Key was already used for a different payment. Use a new key for a new payment."));
        }

        @Test
        void withoutTheHeaderThePaymentIsRecordedAsBefore() throws Exception {
            mockMvc.perform(post(BASE_URL).contentType(MediaType.APPLICATION_JSON).content(CREATE_JSON))
                    .andExpect(status().isCreated());

            verify(settlementAccessService).createSettlement(any(SettlementRequest.class), anyCaller());
            verifyNoMoreInteractions(settlementAccessService);
        }
    }

    // ---------- error responses ----------

    @Nested
    class ErrorResponses {

        @Test
        void outsiderPayerOrReceiverIs400() throws Exception {
            when(settlementAccessService.createSettlement(any(SettlementRequest.class), anyCaller()))
                    .thenThrow(new IllegalArgumentException("The payer must be a member of the group"));

            mockMvc.perform(post(BASE_URL).contentType(MediaType.APPLICATION_JSON).content(CREATE_JSON))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.message").value("The payer must be a member of the group"));
        }

        @Test
        void groupNotShownToTheCallerIs404() throws Exception {
            when(settlementAccessService.createSettlement(any(SettlementRequest.class), anyCaller()))
                    .thenThrow(new GroupNotAccessibleException());

            mockMvc.perform(post(BASE_URL).contentType(MediaType.APPLICATION_JSON).content(CREATE_JSON))
                    .andExpect(status().isNotFound())
                    .andExpect(jsonPath("$.message").value("Group not found"));
        }

        @Test
        void missingSettlementIs404() throws Exception {
            when(settlementAccessService.updateSettlementStatus(eq(SETTLEMENT_ID), eq(SettlementStatus.COMPLETED), any(Caller.class)))
                    .thenThrow(new SettlementNotFoundException("Settlement not found"));

            mockMvc.perform(patch(BASE_URL + "/{id}/status", SETTLEMENT_ID).param("status", "COMPLETED"))
                    .andExpect(status().isNotFound())
                    .andExpect(jsonPath("$.message").value("Settlement not found"));
        }

        @Test
        void nonMemberUpdatingStatusIs404() throws Exception {
            when(settlementAccessService.updateSettlementStatus(
                    eq(SETTLEMENT_ID), eq(SettlementStatus.COMPLETED), any(Caller.class)))
                    .thenThrow(new SettlementNotFoundException("Settlement not found"));

            mockMvc.perform(patch(BASE_URL + "/{id}/status", SETTLEMENT_ID).param("status", "COMPLETED"))
                    .andExpect(status().isNotFound())
                    .andExpect(jsonPath("$.message").value("Settlement not found"));
        }

        @Test
        void completingACancelledSettlementIs409() throws Exception {
            when(settlementAccessService.updateSettlementStatus(
                    eq(SETTLEMENT_ID), eq(SettlementStatus.COMPLETED), any(Caller.class)))
                    .thenThrow(new SettlementStateConflictException(
                            "This payment was cancelled, so it can't be confirmed as received."));

            mockMvc.perform(patch(BASE_URL + "/{id}/status", SETTLEMENT_ID).param("status", "COMPLETED"))
                    .andExpect(status().isConflict())
                    .andExpect(jsonPath("$.message").value(
                            "This payment was cancelled, so it can't be confirmed as received."));
        }

        @Test
        void confirmingAPaymentThatIsNotClaimedIs409() throws Exception {
            when(settlementAccessService.confirmPayment(eq(SETTLEMENT_ID), any(Caller.class)))
                    .thenThrow(new SettlementStateConflictException(
                            "This payment hasn't been marked as paid yet, so it can't be confirmed as received."));

            mockMvc.perform(post(BASE_URL + "/{id}/confirm", SETTLEMENT_ID))
                    .andExpect(status().isConflict())
                    .andExpect(jsonPath("$.message").value(
                            "This payment hasn't been marked as paid yet, so it can't be confirmed as received."));
        }

        @Test
        void claimingByTheReceiverIs403() throws Exception {
            when(settlementAccessService.claimPayment(eq(SETTLEMENT_ID), any(Caller.class)))
                    .thenThrow(new OperationNotPermittedException("Only the payer can mark this payment as paid"));

            mockMvc.perform(post(BASE_URL + "/{id}/claim", SETTLEMENT_ID))
                    .andExpect(status().isForbidden())
                    .andExpect(jsonPath("$.message").value("Only the payer can mark this payment as paid"));
        }

        @Test
        void cancellingByThePayerIs403() throws Exception {
            when(settlementAccessService.cancelPayment(eq(SETTLEMENT_ID), any(Caller.class)))
                    .thenThrow(new OperationNotPermittedException("Only the receiver can cancel this payment"));

            mockMvc.perform(post(BASE_URL + "/{id}/cancel", SETTLEMENT_ID))
                    .andExpect(status().isForbidden())
                    .andExpect(jsonPath("$.message").value("Only the receiver can cancel this payment"));
        }

        @Test
        void missingSettlementOnConfirmIs404() throws Exception {
            when(settlementAccessService.confirmPayment(eq(SETTLEMENT_ID), any(Caller.class)))
                    .thenThrow(new SettlementNotFoundException("Settlement not found"));

            mockMvc.perform(post(BASE_URL + "/{id}/confirm", SETTLEMENT_ID))
                    .andExpect(status().isNotFound())
                    .andExpect(jsonPath("$.message").value("Settlement not found"));
        }

        @Test
        void pendingIsNotAStatusThatCanBeSetAndIs400() throws Exception {
            when(settlementAccessService.updateSettlementStatus(eq(SETTLEMENT_ID), eq(SettlementStatus.PENDING), any(Caller.class)))
                    .thenThrow(new IllegalArgumentException("A settlement can only be marked as CLAIMED, SETTLED or CANCELLED"));

            mockMvc.perform(patch(BASE_URL + "/{id}/status", SETTLEMENT_ID).param("status", "PENDING"))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.message").value("A settlement can only be marked as CLAIMED, SETTLED or CANCELLED"));
        }

        @Test
        void groupServiceDownIs503() throws Exception {
            when(settlementAccessService.createSettlement(any(SettlementRequest.class), anyCaller()))
                    .thenThrow(new GroupServiceUnavailableException());

            mockMvc.perform(post(BASE_URL).contentType(MediaType.APPLICATION_JSON).content(CREATE_JSON))
                    .andExpect(status().isServiceUnavailable())
                    .andExpect(jsonPath("$.message").value("Group service unavailable"));
        }
    }
}
