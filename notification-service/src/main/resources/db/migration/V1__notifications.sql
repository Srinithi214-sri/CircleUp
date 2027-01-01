-- The tables as Hibernate used to make them (ddl-auto=update). On a database from before Flyway they already
-- exist, so every statement here does nothing; the names are Hibernate's own, so nothing is made twice.
CREATE TABLE IF NOT EXISTS notifications (
    id           uuid PRIMARY KEY,
    recipient_id uuid NOT NULL,
    sender_id    uuid NOT NULL,
    group_id     uuid NOT NULL,
    type         varchar(50) NOT NULL,
    message      varchar(500) NOT NULL,
    reference_id uuid,
    is_read      boolean NOT NULL,
    created_at   timestamptz(6) NOT NULL
);
CREATE INDEX IF NOT EXISTS idxbvwyq7plwi5ik3gw380q02jyo ON notifications (recipient_id, created_at);

CREATE TABLE IF NOT EXISTS notification_preferences (
    user_id uuid PRIMARY KEY
);
CREATE TABLE IF NOT EXISTS disabled_notification_types (
    user_id uuid NOT NULL REFERENCES notification_preferences (user_id),
    type    varchar(50) NOT NULL,
    PRIMARY KEY (user_id, type)
);
CREATE TABLE IF NOT EXISTS muted_groups (
    user_id  uuid NOT NULL REFERENCES notification_preferences (user_id),
    group_id uuid NOT NULL,
    PRIMARY KEY (user_id, group_id)
);

CREATE TABLE IF NOT EXISTS push_subscriptions (
    id       uuid PRIMARY KEY,
    user_id  uuid NOT NULL,
    endpoint varchar(1000) NOT NULL CONSTRAINT uk6vabkyu7g789ehysoff7cfumf UNIQUE,
    p256dh   varchar(200) NOT NULL,
    auth     varchar(100) NOT NULL
);
CREATE INDEX IF NOT EXISTS idxldawhq2p517brb39lcludmg1b ON push_subscriptions (user_id);
