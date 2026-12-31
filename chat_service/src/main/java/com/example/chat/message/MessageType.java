package com.example.chat.message;

public enum MessageType {
    TEXT,
    EVENT_POLL,
    EXPENSE_ACTIVITY,
    SETTLEMENT_ACTIVITY,
    EVENT_ACTIVITY,
    ATTACHMENT,
    /** A line written by the app itself, such as "Asha started a call". People can't send these. */
    SYSTEM;

    public boolean isActivity() {
        return this == EXPENSE_ACTIVITY || this == SETTLEMENT_ACTIVITY || this == EVENT_ACTIVITY;
    }
}
