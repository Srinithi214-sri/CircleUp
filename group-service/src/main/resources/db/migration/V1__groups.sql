-- The tables as Hibernate used to make them (ddl-auto=update). On a database from before Flyway they already
-- exist, so every statement here does nothing; the names are Hibernate's own, so nothing is made twice.
CREATE TABLE IF NOT EXISTS groups (
    group_id          uuid PRIMARY KEY,
    group_name        varchar(100) NOT NULL,
    group_description varchar(500),
    created_at        date NOT NULL
);

CREATE TABLE IF NOT EXISTS group_memberships (
    id           uuid PRIMARY KEY,
    group_id     uuid NOT NULL REFERENCES groups (group_id),
    user_id      uuid NOT NULL,
    display_name varchar(100),
    role         varchar(10) NOT NULL CHECK (role IN ('MEMBER', 'ADMIN', 'OWNER')),
    joined_at    timestamptz(6) NOT NULL,
    CONSTRAINT uk9av1qwqwmki0a1whrqvi26t8t UNIQUE (group_id, user_id)
);
CREATE INDEX IF NOT EXISTS idx6wce3hq9slog6235crg0qn4q6 ON group_memberships (user_id);

CREATE TABLE IF NOT EXISTS group_invites (
    invite_id       uuid PRIMARY KEY,
    group_id        uuid NOT NULL REFERENCES groups (group_id),
    channel         varchar(10) NOT NULL CHECK (channel IN ('EMAIL', 'PHONE')),
    recipient       varchar(254) NOT NULL,
    token_hash      varchar(64) NOT NULL CONSTRAINT ukkc1mt7iyt0abbtxd4w1mntulm UNIQUE,
    invited_by      uuid NOT NULL,
    invited_by_name varchar(100),
    created_at      timestamptz(6) NOT NULL,
    expires_at      timestamptz(6) NOT NULL,
    accepted_at     timestamptz(6),
    accepted_by     uuid
);

-- Groups used to have a shared invite code. Older databases still require one, so creating a group would fail.
-- The old codes are kept but no longer used. (A new database never had the column.)
ALTER TABLE groups ADD COLUMN IF NOT EXISTS invite_code varchar(16);
ALTER TABLE groups ALTER COLUMN invite_code DROP NOT NULL;
