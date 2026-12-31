package com.circleup.expense_service.enums;

/**
 * A payment attempt: PENDING (started) -> CLAIMED (the payer says they paid) -> SETTLED (the
 * receiver confirmed it arrived), or CLAIMED -> CANCELLED (the receiver did not confirm it).
 * SETTLED and CANCELLED are final; a payment after a cancellation is a new attempt.
 * Only settled payments change balances.
 */
public enum SettlementStatus {
    PENDING,
    CLAIMED,
    SETTLED,
    CANCELLED,
    /**
     * Before the confirmation flow: a payment marked as paid, which counted in balances.
     * V5 turns these rows into SETTLED; still readable, and treated as settled, in case one remains.
     * Never set any more.
     */
    COMPLETED;

    /** Whether the payment counts in balances and debts: SETTLED, or the earlier COMPLETED. */
    public boolean isSettled() {
        return this == SETTLED || this == COMPLETED;
    }
}
