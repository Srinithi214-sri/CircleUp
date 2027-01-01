-- Groups used to have a shared invite code. Older databases still require one, and ddl-auto=update never
-- removes that rule, so creating a group would fail. The old codes are kept but no longer used.
-- A new database never had the column: the first line adds it so that the second one always works.
ALTER TABLE groups ADD COLUMN IF NOT EXISTS invite_code varchar(16);
ALTER TABLE groups ALTER COLUMN invite_code DROP NOT NULL;
