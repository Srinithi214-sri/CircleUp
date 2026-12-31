package com.circleup.expense_service.service;

import java.util.List;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;

import com.circleup.expense_service.dto.BalanceResponse;
import com.circleup.expense_service.dto.DebtResponse;
import com.circleup.expense_service.dto.ExpenseRequest;
import com.circleup.expense_service.dto.ExpenseResponse;
import com.circleup.expense_service.dto.ExpenseShareRequest;
import com.circleup.expense_service.exception.ExpenseNotFoundException;
import com.circleup.expense_service.exception.GroupNotAccessibleException;
import com.circleup.expense_service.exception.OperationNotPermittedException;
import com.circleup.expense_service.group.GroupAccess;
import com.circleup.expense_service.group.GroupView;
import com.circleup.expense_service.security.Caller;
import com.circleup.expense_service.util.Uuids;

/**
 * Expenses and group-service:
 * <ul>
 * <li>create: the caller, the payer and every participant must be group members; the caller
 * becomes the expense's creator</li>
 * <li>read (one expense, group history, balances, debts): group members only. One expense of
 * another group answers 404 Expense not found; another group's history, balances or debts
 * answer 404 Group not found.</li>
 * <li>edit and delete: the expense's creator or the group's current owner (ADMIN gets nothing
 * extra); an expense with no recorded creator: the owner only; an expense cannot move groups</li>
 * </ul>
 * Legacy expenses (group ID not a UUID) cannot be checked with group-service, so they are
 * treated as missing: 404 for reads and changes, and never sent to group-service. A non-UUID
 * group ID in a read request answers 400.
 *
 * <p>Not transactional on purpose: group-service is asked first, outside any transaction, and
 * only then does ExpenseService open its own, which re-checks the stored expense.
 */
@Service
public class ExpenseAccessService {

    private static final String EXPENSE_NOT_FOUND = "Expense not found";

    private final ExpenseService expenseService;
    private final BalanceService balanceService;
    private final GroupAccess groupAccess;
    private final NotificationClient notificationClient;
    private final ExpenseEvents expenseEvents;

    public ExpenseAccessService(
            ExpenseService expenseService,
            BalanceService balanceService,
            GroupAccess groupAccess,
            NotificationClient notificationClient,
            ExpenseEvents expenseEvents) {
        this.expenseService = expenseService;
        this.balanceService = balanceService;
        this.groupAccess = groupAccess;
        this.notificationClient = notificationClient;
        this.expenseEvents = expenseEvents;
    }

    public ExpenseResponse createExpense(ExpenseRequest request, Caller caller) {
        normalizeIds(request);
        GroupView group = groupAccess.requireMembership(request.getGroupId(), caller);
        requireParticipantsAreMembers(group, request);
        ExpenseResponse created = expenseService.createExpense(request, caller.userId());
        // The expense is already committed here; a failed notification cannot undo or fail it
        notificationClient.expenseCreated(created, caller);
        return created;
    }

    // The expense is loaded (in its own read-only transaction) before group-service is asked,
    // and only returned once the caller's membership of its group is confirmed.
    public ExpenseResponse getExpenseById(String expenseId, Caller caller) {
        ExpenseResponse expense = expenseService.getExpenseById(expenseId);
        if (Uuids.isLegacyGroupId(expense.getGroupId())) {
            throw new ExpenseNotFoundException(EXPENSE_NOT_FOUND);
        }
        try {
            groupAccess.requireMembership(expense.getGroupId(), caller);
        } catch (GroupNotAccessibleException e) {
            throw new ExpenseNotFoundException(EXPENSE_NOT_FOUND);
        }
        return expense;
    }

    public Page<ExpenseResponse> getGroupExpenses(String groupId, Pageable pageable, Caller caller) {
        return expenseService.getGroupExpenses(groupAccess.requireMemberGroupId(groupId, caller), pageable);
    }

    public ExpenseResponse updateExpense(String expenseId, ExpenseRequest request, Caller caller) {
        ChangeableExpense changeable = changeableExpense(expenseId, caller);
        requireCreatorOrOwner(changeable, caller);

        normalizeIds(request);
        if (!changeable.access().groupId().equals(request.getGroupId())) {
            throw new IllegalArgumentException("An expense cannot be moved to another group");
        }
        requireParticipantsAreMembers(changeable.group(), request);

        return expenseService.updateExpense(expenseId, request, changeable.access());
    }

    public void deleteExpense(String expenseId, Caller caller) {
        ChangeableExpense changeable = changeableExpense(expenseId, caller);
        requireCreatorOrOwner(changeable, caller);
        expenseService.deleteExpense(expenseId, changeable.access());
        // The delete is already committed here (ExpenseService's own transaction); chat-service
        // marks the expense's chat card as deleted, whether the creator or the owner deleted it
        expenseEvents.expenseDeleted(changeable.access().groupId(), expenseId);
    }

    public List<DebtResponse> getSimplifiedDebts(String groupId, Caller caller) {
        return balanceService.getSimplifiedDebts(groupAccess.requireMemberGroupId(groupId, caller));
    }

    public List<BalanceResponse> getBalances(String groupId, Caller caller) {
        return balanceService.getMemberBalances(groupAccess.requireMemberGroupId(groupId, caller));
    }

    // ---------- helpers ----------

    private record ChangeableExpense(ExpenseAccess access, GroupView group) {
    }

    // The expense and its group, for an edit or delete. Answers 404 when the expense does not
    // exist, is legacy (its owner cannot be looked up), or group-service will not show the caller
    // its group.
    private ChangeableExpense changeableExpense(String expenseId, Caller caller) {
        ExpenseAccess access = expenseService.findExpenseAccess(expenseId)
                .filter(found -> !Uuids.isLegacyGroupId(found.groupId()))
                .orElseThrow(() -> new ExpenseNotFoundException(EXPENSE_NOT_FOUND));
        try {
            return new ChangeableExpense(access, groupAccess.requireMembership(access.groupId(), caller));
        } catch (GroupNotAccessibleException e) {
            throw new ExpenseNotFoundException(EXPENSE_NOT_FOUND);
        }
    }

    private static void requireCreatorOrOwner(ChangeableExpense changeable, Caller caller) {
        boolean isCreator = caller.userId().equals(changeable.access().createdBy());
        boolean isOwner = changeable.group().isOwner(caller.userId());
        if (!isCreator && !isOwner) {
            throw new OperationNotPermittedException(
                    "Only the expense creator or the group owner can change this expense");
        }
    }

    private static void requireParticipantsAreMembers(GroupView group, ExpenseRequest request) {
        if (!GroupAccess.isMember(group, request.getPaidBy())) {
            throw new IllegalArgumentException("The payer must be a member of the group");
        }
        for (ExpenseShareRequest share : request.getShares()) {
            if (share == null || !GroupAccess.isMember(group, share.getUserId())) {
                throw new IllegalArgumentException("Every participant must be a member of the group");
            }
        }
    }

    // Store IDs in one canonical (lower-case) form, so the same user or group always compares
    // equal. Request validation has already checked they are UUIDs.
    private static void normalizeIds(ExpenseRequest request) {
        request.setGroupId(Uuids.normalize(request.getGroupId()));
        request.setPaidBy(Uuids.normalize(request.getPaidBy()));
        for (ExpenseShareRequest share : request.getShares()) {
            if (share != null) {
                share.setUserId(Uuids.normalize(share.getUserId()));
            }
        }
    }
}
