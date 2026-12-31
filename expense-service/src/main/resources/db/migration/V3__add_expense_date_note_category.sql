-- The day an expense happened (chosen by the user), and an optional note and category.
-- All nullable and without defaults: existing rows are not changed and keep NULL.
ALTER TABLE expenses ADD COLUMN expense_date DATE;
ALTER TABLE expenses ADD COLUMN note VARCHAR(500);
ALTER TABLE expenses ADD COLUMN category VARCHAR(50);
