CREATE TABLE IF NOT EXISTS event_reminder_deliveries (
    delivery_id UUID PRIMARY KEY,
    job_id UUID NOT NULL,
    event_id UUID NOT NULL,
    user_id UUID NOT NULL,
    status VARCHAR(20) NOT NULL DEFAULT 'PENDING',
    attempts INT NOT NULL DEFAULT 0,
    last_error VARCHAR(500),
    sent_at TIMESTAMPTZ,
    created_at TIMESTAMPTZ NOT NULL,
    updated_at TIMESTAMPTZ NOT NULL,
    CONSTRAINT fk_event_reminder_deliveries_job FOREIGN KEY (job_id) REFERENCES event_scheduled_jobs(job_id) ON DELETE CASCADE,
    CONSTRAINT uk_event_reminder_deliveries_job_user UNIQUE (job_id, user_id),
    CONSTRAINT event_reminder_deliveries_status_check CHECK (status IN ('PENDING', 'SENT', 'FAILED'))
);

CREATE INDEX IF NOT EXISTS idx_event_reminder_deliveries_job_status
    ON event_reminder_deliveries (job_id, status);
