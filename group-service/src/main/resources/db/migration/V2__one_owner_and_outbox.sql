-- Every group has exactly one owner. Two handovers at the same moment could break that before, so first repair
-- any group that has two owners (the one who joined first stays) or none (the longest-standing admin, or else
-- the longest-standing member, becomes the owner).
UPDATE group_memberships SET role = 'ADMIN'
WHERE id IN (
    SELECT id FROM (
        SELECT id, row_number() OVER (PARTITION BY group_id ORDER BY joined_at, id) AS place
        FROM group_memberships WHERE role = 'OWNER'
    ) owners WHERE place > 1
);
UPDATE group_memberships SET role = 'OWNER'
WHERE id IN (
    SELECT DISTINCT ON (group_id) id
    FROM group_memberships m
    WHERE NOT EXISTS (SELECT 1 FROM group_memberships o WHERE o.group_id = m.group_id AND o.role = 'OWNER')
    ORDER BY group_id, (role = 'ADMIN') DESC, joined_at, id
);
-- From now on the database itself refuses a second owner
CREATE UNIQUE INDEX one_owner_per_group ON group_memberships (group_id) WHERE role = 'OWNER';

-- Finding a group's invites, and deleting old ones
CREATE INDEX idx_group_invites_group ON group_invites (group_id);
CREATE INDEX idx_group_invites_expires ON group_invites (expires_at);

-- Changes the other services still have to hear about. A row is saved together with the change itself and
-- deleted once Valkey has the message, so nothing is lost while Valkey is down (see OutboxRelay).
CREATE TABLE outbox_events (
    id         bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    message_id uuid NOT NULL UNIQUE,
    stream     varchar(100) NOT NULL,
    fields     text NOT NULL,
    created_at timestamptz NOT NULL DEFAULT now()
);

-- One row per invite email, to limit how many someone can send or receive in a day (see InviteEmailLimit)
CREATE TABLE invite_emails (
    id        bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    sender_id uuid NOT NULL,
    recipient varchar(254) NOT NULL,
    sent_at   timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX idx_invite_emails_sender ON invite_emails (sender_id, sent_at);
CREATE INDEX idx_invite_emails_recipient ON invite_emails (recipient, sent_at);
