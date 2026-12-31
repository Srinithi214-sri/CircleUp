-- Payments now go PENDING -> CLAIMED (the payer says they paid) -> SETTLED (the receiver confirmed),
-- or CLAIMED -> CANCELLED. A COMPLETED payment was already marked as paid and counted in balances,
-- which is exactly what SETTLED means now, so those rows are renamed in place: nothing is deleted
-- and balances do not change. PENDING and CANCELLED rows keep their status; a PENDING payment is
-- never treated as claimed. The status column (VARCHAR(30), no CHECK) already fits the new values.
UPDATE settlements SET status = 'SETTLED' WHERE status = 'COMPLETED';
