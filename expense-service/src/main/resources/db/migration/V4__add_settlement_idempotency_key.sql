-- The Idempotency-Key a payment was recorded with, so a retried request returns the same payment
-- instead of recording it twice. Nullable: existing rows, and payments sent without a key, keep NULL.
ALTER TABLE settlements ADD COLUMN idempotency_key VARCHAR(100);

-- One payment per key in a group. This is what stops two copies of a request that arrive at the
-- same moment. PostgreSQL treats NULLs as distinct, so payments without a key are not limited.
ALTER TABLE settlements
    ADD CONSTRAINT uk_settlements_group_idempotency_key UNIQUE (group_id, idempotency_key);
