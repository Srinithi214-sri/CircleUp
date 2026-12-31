package com.example.chat.report;

public enum ReportStatus {
    OPEN,
    UNDER_REVIEW,
    ACTIONED,
    DISMISSED;

    public boolean canTransitionTo(ReportStatus target) {
        if (target == null || target == this) {
            return false;
        }
        return switch (this) {
            case OPEN -> target == UNDER_REVIEW || target == ACTIONED || target == DISMISSED;
            case UNDER_REVIEW -> target == ACTIONED || target == DISMISSED;
            case ACTIONED, DISMISSED -> false;
        };
    }
}
