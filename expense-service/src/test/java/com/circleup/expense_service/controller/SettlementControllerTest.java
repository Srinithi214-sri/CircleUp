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
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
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
import org.springframework.http.MediaType;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import com.circleup.expense_service.client.GroupAccess;
import com.circleup.expense_service.dto.SettlementRequest;
import com.circleup.expense_service.exception.NotGroupMemberException;
import com.circleup.expense_service.dto.SettlementResponse;
import com.circleup.expense_service.enums.SettlementStatus;
import com.circleup.expense_service.service.SettlementService;
import com.circleup.expense_service.security.AuthenticatedRequests;
import com.circleup.expense_service.security.TestJwt;

@WebMvcTest(SettlementController.class)
// Real security config; every request carries a valid test JWT (see AuthenticatedRequests)
@Import(AuthenticatedRequests.class)
class SettlementControllerTest {

    private static final String BASE_URL = "/api/settlements";
    private static final String GROUP_ID = "group-1";
    private static final String SETTLEMENT_ID = "settlement-1";
    private static final LocalDateTime CREATED_AT = LocalDateTime.of(2026, 12, 5, 14, 20, 30);

    @DynamicPropertySource
    static void jwtPublicKey(DynamicPropertyRegistry registry) {
        TestJwt.registerPublicKey(registry);
    }

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private SettlementService settlementService;

    // Stand-in for the gRPC calls to group-service: lets everyone in unless a test says otherwise.
    // GroupAccessTest tests the real checks.
    @MockitoBean
    private GroupAccess groupAccess;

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

    // ---------- POST /api/settlements ----------

    @Test
    void createSettlementReturns201WithPendingSettlement() throws Exception {
        String json = """
                {
                  "groupId": "group-1",
                  "paidBy": "bob",
                  "paidTo": "alice",
                  "amount": 45.50
                }
                """;
        when(settlementService.createSettlement(any(SettlementRequest.class))).thenReturn(
                response(SETTLEMENT_ID, "bob", "alice", "45.50", SettlementStatus.PENDING, CREATED_AT));

        mockMvc.perform(post(BASE_URL).contentType(MediaType.APPLICATION_JSON).content(json))
                .andExpect(status().isCreated())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andExpect(jsonPath("$.settlementId").value(SETTLEMENT_ID))
                .andExpect(jsonPath("$.groupId").value(GROUP_ID))
                .andExpect(jsonPath("$.paidBy").value("bob"))
                .andExpect(jsonPath("$.paidTo").value("alice"))
                .andExpect(jsonPath("$.amount").value(45.50))
                .andExpect(jsonPath("$.status").value("PENDING"))
                .andExpect(jsonPath("$.createdAt").value("2026-12-05T14:20:30"));

        ArgumentCaptor<SettlementRequest> captor = ArgumentCaptor.forClass(SettlementRequest.class);
        verify(settlementService).createSettlement(captor.capture());
        SettlementRequest sent = captor.getValue();

        assertThat(sent.getGroupId()).isEqualTo(GROUP_ID);
        assertThat(sent.getPaidBy()).isEqualTo("bob");
        assertThat(sent.getPaidTo()).isEqualTo("alice");
        assertThat(sent.getAmount()).isEqualByComparingTo("45.50");
        // The current user, the payer and the receiver must all be in the group
        verify(groupAccess).requireMembers(GROUP_ID, List.of("bob", "alice"));
        verifyNoMoreInteractions(settlementService);
    }

    @Test
    void createSettlementReturns403ForNonMembersAndSavesNothing() throws Exception {
        doThrow(new NotGroupMemberException(GROUP_ID)).when(groupAccess).requireMembers(eq(GROUP_ID), anyList());

        mockMvc.perform(post(BASE_URL).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"groupId\": \"group-1\", \"paidBy\": \"bob\", \"paidTo\": \"alice\", \"amount\": 10}"))
                .andExpect(status().isForbidden());

        verifyNoInteractions(settlementService);
    }

    // ---------- GET /api/settlements/{id} ----------

    @Test
    void getSettlementByIdReturns200() throws Exception {
        when(settlementService.getSettlementById(SETTLEMENT_ID)).thenReturn(
                response(SETTLEMENT_ID, "bob", "alice", "30.00", SettlementStatus.COMPLETED, CREATED_AT));

        mockMvc.perform(get(BASE_URL + "/{id}", SETTLEMENT_ID))
                .andExpect(status().isOk())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andExpect(jsonPath("$.settlementId").value(SETTLEMENT_ID))
                .andExpect(jsonPath("$.groupId").value(GROUP_ID))
                .andExpect(jsonPath("$.paidBy").value("bob"))
                .andExpect(jsonPath("$.paidTo").value("alice"))
                .andExpect(jsonPath("$.amount").value(30.00))
                .andExpect(jsonPath("$.status").value("COMPLETED"))
                .andExpect(jsonPath("$.createdAt").value("2026-12-05T14:20:30"));

        verify(settlementService).getSettlementById(SETTLEMENT_ID);
        verify(groupAccess).requireMember(GROUP_ID);
        verifyNoMoreInteractions(settlementService);
    }

    @Test
    void getSettlementByIdReturns403ForNonMembers() throws Exception {
        when(settlementService.getSettlementById(SETTLEMENT_ID)).thenReturn(
                response(SETTLEMENT_ID, "bob", "alice", "30.00", SettlementStatus.COMPLETED, CREATED_AT));
        doThrow(new NotGroupMemberException(GROUP_ID)).when(groupAccess).requireMember(GROUP_ID);

        mockMvc.perform(get(BASE_URL + "/{id}", SETTLEMENT_ID))
                .andExpect(status().isForbidden());
    }

    // ---------- GET /api/settlements?groupId ----------

    @Test
    void listingSettlementsNeedsAGroupId() throws Exception {
        mockMvc.perform(get(BASE_URL))
                .andExpect(status().isBadRequest());

        verifyNoInteractions(settlementService, groupAccess);
    }

    @Test
    void getGroupSettlementsReturns200WithList() throws Exception {
        when(settlementService.getGroupSettlements(GROUP_ID)).thenReturn(List.of(
                response("s-1", "bob", "alice", "10.00", SettlementStatus.PENDING,
                        LocalDateTime.of(2026, 12, 1, 9, 0)),
                response("s-2", "carol", "alice", "20.00", SettlementStatus.COMPLETED,
                        LocalDateTime.of(2026, 12, 2, 9, 0)),
                response("s-3", "dave", "bob", "5.25", SettlementStatus.CANCELLED,
                        LocalDateTime.of(2026, 12, 3, 9, 0))));

        mockMvc.perform(get(BASE_URL).param("groupId", GROUP_ID))
                .andExpect(status().isOk())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andExpect(jsonPath("$", hasSize(3)))
                .andExpect(jsonPath("$[0].settlementId").value("s-1"))
                .andExpect(jsonPath("$[0].status").value("PENDING"))
                .andExpect(jsonPath("$[1].settlementId").value("s-2"))
                .andExpect(jsonPath("$[1].paidBy").value("carol"))
                .andExpect(jsonPath("$[1].status").value("COMPLETED"))
                .andExpect(jsonPath("$[2].settlementId").value("s-3"))
                .andExpect(jsonPath("$[2].amount").value(5.25))
                .andExpect(jsonPath("$[2].status").value("CANCELLED"))
                .andExpect(jsonPath("$[2].createdAt").value("2026-12-03T09:00:00"));

        verify(settlementService).getGroupSettlements(GROUP_ID);
        verify(groupAccess).requireMember(GROUP_ID);
        verifyNoMoreInteractions(settlementService);
    }

    @Test
    void getGroupSettlementsReturnsEmptyArray() throws Exception {
        when(settlementService.getGroupSettlements(GROUP_ID)).thenReturn(List.of());

        mockMvc.perform(get(BASE_URL).param("groupId", GROUP_ID))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(0)));
    }

    @Test
    void getGroupSettlementsReturns403ForNonMembers() throws Exception {
        doThrow(new NotGroupMemberException(GROUP_ID)).when(groupAccess).requireMember(GROUP_ID);

        mockMvc.perform(get(BASE_URL).param("groupId", GROUP_ID))
                .andExpect(status().isForbidden());

        verifyNoInteractions(settlementService);
    }

    // ---------- PATCH /api/settlements/{id}/status ----------

    @Test
    void updateSettlementStatusToCompletedReturns200() throws Exception {
        when(settlementService.getSettlementById(SETTLEMENT_ID)).thenReturn(
                response(SETTLEMENT_ID, "bob", "alice", "40.00", SettlementStatus.PENDING, CREATED_AT));
        when(settlementService.updateSettlementStatus(SETTLEMENT_ID, SettlementStatus.COMPLETED))
                .thenReturn(response(SETTLEMENT_ID, "bob", "alice", "40.00",
                        SettlementStatus.COMPLETED, CREATED_AT));

        mockMvc.perform(patch(BASE_URL + "/{id}/status", SETTLEMENT_ID)
                        .param("status", "COMPLETED"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.settlementId").value(SETTLEMENT_ID))
                .andExpect(jsonPath("$.status").value("COMPLETED"))
                .andExpect(jsonPath("$.amount").value(40.00))
                .andExpect(jsonPath("$.createdAt").value("2026-12-05T14:20:30"));

        verify(settlementService).getSettlementById(SETTLEMENT_ID);
        verify(groupAccess).requireMember(GROUP_ID);
        verify(settlementService).updateSettlementStatus(SETTLEMENT_ID, SettlementStatus.COMPLETED);
        verifyNoMoreInteractions(settlementService);
    }

    // ---------- DELETE /api/settlements/{id} ----------

    @Test
    void deleteSettlementReturns204WithEmptyBody() throws Exception {
        when(settlementService.getSettlementById(SETTLEMENT_ID)).thenReturn(
                response(SETTLEMENT_ID, "bob", "alice", "40.00", SettlementStatus.PENDING, CREATED_AT));

        mockMvc.perform(delete(BASE_URL + "/{id}", SETTLEMENT_ID))
                .andExpect(status().isNoContent())
                .andExpect(content().string(""));

        verify(settlementService).getSettlementById(SETTLEMENT_ID);
        verify(groupAccess).requireMember(GROUP_ID);
        verify(settlementService).deleteSettlement(SETTLEMENT_ID);
        verifyNoMoreInteractions(settlementService);
    }

    @Test
    void deleteSettlementReturns403ForNonMembersAndDeletesNothing() throws Exception {
        when(settlementService.getSettlementById(SETTLEMENT_ID)).thenReturn(
                response(SETTLEMENT_ID, "bob", "alice", "40.00", SettlementStatus.PENDING, CREATED_AT));
        doThrow(new NotGroupMemberException(GROUP_ID)).when(groupAccess).requireMember(GROUP_ID);

        mockMvc.perform(delete(BASE_URL + "/{id}", SETTLEMENT_ID))
                .andExpect(status().isForbidden());

        verify(settlementService, never()).deleteSettlement(any());
    }
}
