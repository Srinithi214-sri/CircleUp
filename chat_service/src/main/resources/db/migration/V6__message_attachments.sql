CREATE TABLE IF NOT EXISTS chat_message_attachments (
    id BIGSERIAL PRIMARY KEY,
    message_id BIGINT NOT NULL REFERENCES chat_messages(id) ON DELETE CASCADE,
    media_id UUID NOT NULL,
    content_type VARCHAR(100) NOT NULL,
    size_bytes BIGINT NOT NULL,
    original_filename VARCHAR(255) NOT NULL,
    has_thumbnail BOOLEAN NOT NULL DEFAULT FALSE,
    CONSTRAINT uk_chat_message_attachments_message_media UNIQUE (message_id, media_id)
);

CREATE INDEX IF NOT EXISTS idx_chat_message_attachments_message ON chat_message_attachments (message_id);
CREATE INDEX IF NOT EXISTS idx_chat_message_attachments_media ON chat_message_attachments (media_id);
