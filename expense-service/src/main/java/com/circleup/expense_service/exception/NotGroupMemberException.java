package com.circleup.expense_service.exception;

// The current user is not a member of the group the expense or settlement belongs to -> 403
public class NotGroupMemberException extends RuntimeException {
    public NotGroupMemberException(String groupId) {
        super("You are not a member of group " + groupId);
    }
}
