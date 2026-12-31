-- Who created each expense (the userId from their JWT), so that only the creator or the
-- group owner can edit or delete it.
-- Nullable: expenses created before this migration have no recorded creator and keep NULL.
-- Existing rows are not changed.
ALTER TABLE expenses ADD COLUMN created_by UUID;
