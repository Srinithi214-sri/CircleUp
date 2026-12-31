CREATE TABLE IF NOT EXISTS message_reports (
    id BIGSERIAL PRIMARY KEY,
    message_id BIGINT NOT NULL REFERENCES chat_messages(id) ON DELETE CASCADE,
    group_id UUID NOT NULL,
    reporter_id UUID NOT NULL,
    reason VARCHAR(40) NOT NULL,
    details VARCHAR(1000),
    status VARCHAR(24) NOT NULL DEFAULT 'OPEN',
    reviewed_by UUID,
    reviewed_at TIMESTAMPTZ,
    resolution_note VARCHAR(500),
    action_deleted_message BOOLEAN NOT NULL DEFAULT FALSE,
    created_at TIMESTAMPTZ NOT NULL,
    CONSTRAINT uk_message_reports_message_reporter UNIQUE (message_id, reporter_id),
    CONSTRAINT message_reports_status_check CHECK (status IN ('OPEN', 'UNDER_REVIEW', 'ACTIONED', 'DISMISSED')),
    CONSTRAINT message_reports_reason_check CHECK (reason IN ('HARASSMENT', 'SPAM', 'HATE_SPEECH', 'VIOLENCE', 'NSFW', 'OTHER'))
);

CREATE INDEX IF NOT EXISTS idx_message_reports_status_created ON message_reports (status, created_at);
CREATE INDEX IF NOT EXISTS idx_message_reports_group_reporter ON message_reports (group_id, reporter_id);
