ALTER TABLE chat_messages
    ADD COLUMN IF NOT EXISTS client_message_id VARCHAR(64);

CREATE UNIQUE INDEX IF NOT EXISTS uk_chat_messages_group_sender_client_msg
    ON chat_messages (group_id, sender_id, client_message_id)
    WHERE client_message_id IS NOT NULL;

CREATE TABLE IF NOT EXISTS chat_group_read_state (
    group_id UUID NOT NULL,
    user_id UUID NOT NULL,
    last_delivered_message_id BIGINT NOT NULL DEFAULT 0,
    last_read_message_id BIGINT NOT NULL DEFAULT 0,
    delivered_at TIMESTAMPTZ,
    read_at TIMESTAMPTZ,
    PRIMARY KEY (group_id, user_id)
);

CREATE INDEX IF NOT EXISTS idx_chat_group_read_state_group ON chat_group_read_state (group_id);
