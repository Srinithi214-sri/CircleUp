package com.circleup.expense_service.exception;

/**
 * The group does not exist, or the caller is not a member of it. group-service answers 404 in
 * both cases, so they cannot be told apart. Answered with 404.
 */
public class GroupNotAccessibleException extends RuntimeException {

    public GroupNotAccessibleException() {
        super("Group not found");
    }
}
