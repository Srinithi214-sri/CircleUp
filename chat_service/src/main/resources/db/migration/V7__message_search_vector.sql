ALTER TABLE chat_messages
    ADD COLUMN IF NOT EXISTS search_vector tsvector
        GENERATED ALWAYS AS (to_tsvector('english', coalesce(content, ''))) STORED;

CREATE INDEX IF NOT EXISTS idx_chat_messages_search_vector
    ON chat_messages USING GIN (search_vector)
    WHERE deleted_at IS NULL;
