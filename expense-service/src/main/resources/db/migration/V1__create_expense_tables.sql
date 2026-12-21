
CREATE TABLE expenses (
    expense_id VARCHAR(255) PRIMARY KEY,
    group_id VARCHAR(255) NOT NULL,
    description VARCHAR(500) NOT NULL,
    amount NUMERIC(12, 2) NOT NULL,
    paid_by VARCHAR(255) NOT NULL,
    split_type VARCHAR(30) NOT NULL,
    created_at TIMESTAMP NOT NULL
);

CREATE TABLE expense_shares (
    id BIGSERIAL PRIMARY KEY,
    expense_id VARCHAR(255) NOT NULL,
    user_id VARCHAR(255) NOT NULL,
    amount NUMERIC(12, 2) NOT NULL,
    percentage NUMERIC(5, 2),

    CONSTRAINT fk_expense_shares_expense
        FOREIGN KEY (expense_id)
        REFERENCES expenses(expense_id)
        ON DELETE CASCADE
);

CREATE TABLE settlements (
    settlement_id VARCHAR(255) PRIMARY KEY,
    group_id VARCHAR(255) NOT NULL,
    paid_by VARCHAR(255) NOT NULL,
    paid_to VARCHAR(255) NOT NULL,
    amount NUMERIC(12, 2) NOT NULL,
    status VARCHAR(30) NOT NULL,
    created_at TIMESTAMP NOT NULL
);

CREATE INDEX idx_expenses_group_id ON expenses(group_id);
CREATE INDEX idx_expense_shares_expense_id ON expense_shares(expense_id);
CREATE INDEX idx_settlements_group_id ON settlements(group_id);
