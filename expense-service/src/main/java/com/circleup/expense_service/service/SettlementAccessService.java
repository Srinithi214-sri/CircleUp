package com.circleup.expense_service.service;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;

import com.circleup.expense_service.dto.SettlementRequest;
import com.circleup.expense_service.dto.SettlementResponse;
import com.circleup.expense_service.enums.SettlementStatus;
import com.circleup.expense_service.exception.GroupNotAccessibleException;
import com.circleup.expense_service.exception.SettlementNotFoundException;
import com.circleup.expense_service.group.GroupAccess;
import com.circleup.expense_service.group.GroupView;
import com.circleup.expense_service.security.Caller;
import com.circleup.expense_service.util.Uuids;

/**
 * Settlements and group-service:
 * <ul>
 * <li>create: the caller, the payer and the receiver must all be members of the group, so a
 * payment can never bring an outsider into the group's balances</li>
 * <li>read (one settlement, group history): group members only. One settlement of another
 * group answers 404 Settlement not found; another group's history answers 404 Group not found.
 * Legacy settlements (group ID not a UUID) cannot be checked, so they are treated as missing;
 * a non-UUID group ID in a history request answers 400.</li>
 * <li>mark as completed: any member of the settlement's group, checked the same way as reading
 * it (404 Settlement not found otherwise); the status rules stay in SettlementService</li>
 * </ul>
 *
 * <p>Not transactional on purpose: group-service is asked first, outside any transaction, and
 * only then does SettlementService open its own.
 */
@Service
public class SettlementAccessService {

    private static final String SETTLEMENT_NOT_FOUND = "Settlement not found";

    private final SettlementService settlementService;
    private final GroupAccess groupAccess;

    public SettlementAccessService(SettlementService settlementService, GroupAccess groupAccess) {
        this.settlementService = settlementService;
        this.groupAccess = groupAccess;
    }

    public SettlementResponse createSettlement(SettlementRequest request, Caller caller) {
        request.setGroupId(Uuids.normalize(request.getGroupId()));
        request.setPaidBy(Uuids.normalize(request.getPaidBy()));
        request.setPaidTo(Uuids.normalize(request.getPaidTo()));

        GroupView group = groupAccess.requireMembership(request.getGroupId(), caller);

        if (!GroupAccess.isMember(group, request.getPaidBy())) {
            throw new IllegalArgumentException("The payer must be a member of the group");
        }
        if (!GroupAccess.isMember(group, request.getPaidTo())) {
            throw new IllegalArgumentException("The receiver must be a member of the group");
        }
        return settlementService.createSettlement(request);
    }

    // The settlement is loaded (in its own read-only transaction) before group-service is asked,
    // and only returned once the caller's membership of its group is confirmed.
    public SettlementResponse getSettlementById(String settlementId, Caller caller) {
        SettlementResponse settlement = settlementService.getSettlementById(settlementId);
        if (Uuids.isLegacyGroupId(settlement.getGroupId())) {
            throw new SettlementNotFoundException(SETTLEMENT_NOT_FOUND);
        }
        try {
            groupAccess.requireMembership(settlement.getGroupId(), caller);
        } catch (GroupNotAccessibleException e) {
            throw new SettlementNotFoundException(SETTLEMENT_NOT_FOUND);
        }
        return settlement;
    }

    public Page<SettlementResponse> getGroupSettlements(String groupId, Pageable pageable, Caller caller) {
        return settlementService.getGroupSettlements(
                groupAccess.requireMemberGroupId(groupId, caller), pageable);
    }

    // Membership is checked first, outside any transaction, by reading the settlement as the
    // caller; only then does SettlementService open its own transaction to change the status.
    // A settlement's group never changes, so nothing needs re-checking inside that transaction.
    public SettlementResponse updateSettlementStatus(String settlementId, SettlementStatus status, Caller caller) {
        getSettlementById(settlementId, caller);
        return settlementService.updateSettlementStatus(settlementId, status);
    }
}
