package com.example.chat.message;

public enum MessageType {
    TEXT,
    EVENT_POLL,
    EXPENSE_ACTIVITY,
    SETTLEMENT_ACTIVITY,
    EVENT_ACTIVITY;

    public boolean isActivity() {
        return this == EXPENSE_ACTIVITY || this == SETTLEMENT_ACTIVITY || this == EVENT_ACTIVITY;
    }
}
