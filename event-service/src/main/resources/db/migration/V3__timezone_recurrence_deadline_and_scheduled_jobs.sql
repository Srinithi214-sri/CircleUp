ALTER TABLE events
    ADD COLUMN IF NOT EXISTS time_zone VARCHAR(64) NOT NULL DEFAULT 'UTC';

ALTER TABLE events
    ADD COLUMN IF NOT EXISTS rsvp_deadline TIMESTAMPTZ;

ALTER TABLE events
    ADD COLUMN IF NOT EXISTS recurrence_rule VARCHAR(20) NOT NULL DEFAULT 'NONE';

ALTER TABLE events
    ADD COLUMN IF NOT EXISTS recurrence_count INT;

ALTER TABLE events
    ADD COLUMN IF NOT EXISTS reminder_offsets_minutes VARCHAR(128) NOT NULL DEFAULT '60,1440';

DO $$
BEGIN
    IF NOT EXISTS (SELECT 1 FROM pg_constraint WHERE conname = 'events_recurrence_rule_check') THEN
        ALTER TABLE events
            ADD CONSTRAINT events_recurrence_rule_check
            CHECK (recurrence_rule IN ('NONE', 'DAILY', 'WEEKLY', 'MONTHLY'));
    END IF;
END $$;

CREATE TABLE IF NOT EXISTS event_scheduled_jobs (
    job_id UUID PRIMARY KEY,
    event_id UUID NOT NULL,
    group_id UUID NOT NULL,
    job_type VARCHAR(32) NOT NULL,
    idempotency_key VARCHAR(200) NOT NULL UNIQUE,
    minutes_before INT NOT NULL,
    scheduled_for TIMESTAMPTZ NOT NULL,
    status VARCHAR(20) NOT NULL DEFAULT 'PENDING',
    attempts INT NOT NULL DEFAULT 0,
    max_attempts INT NOT NULL DEFAULT 5,
    next_attempt_at TIMESTAMPTZ NOT NULL,
    locked_by VARCHAR(100),
    locked_until TIMESTAMPTZ,
    last_error VARCHAR(500),
    payload_json TEXT,
    created_at TIMESTAMPTZ NOT NULL,
    updated_at TIMESTAMPTZ NOT NULL,
    CONSTRAINT fk_event_scheduled_jobs_event FOREIGN KEY (event_id) REFERENCES events(event_id) ON DELETE CASCADE,
    CONSTRAINT event_scheduled_jobs_status_check
        CHECK (status IN ('PENDING', 'RUNNING', 'SENT', 'CANCELLED', 'FAILED'))
);

CREATE INDEX IF NOT EXISTS idx_event_scheduled_jobs_due
    ON event_scheduled_jobs (status, next_attempt_at);
CREATE INDEX IF NOT EXISTS idx_event_scheduled_jobs_event_status
    ON event_scheduled_jobs (event_id, status);
CREATE INDEX IF NOT EXISTS idx_event_scheduled_jobs_locked_until
    ON event_scheduled_jobs (status, locked_until);
