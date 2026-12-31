CREATE TABLE IF NOT EXISTS calls (
    call_id UUID PRIMARY KEY,
    event_id UUID,
    group_id UUID NOT NULL,
    event_title VARCHAR(200),
    host_user_id UUID NOT NULL,
    host_name VARCHAR(100) NOT NULL,
    room_name VARCHAR(120) NOT NULL,
    status VARCHAR(20) NOT NULL,
    ended_reason VARCHAR(32),
    started_at TIMESTAMPTZ NOT NULL,
    ended_at TIMESTAMPTZ,
    updated_at TIMESTAMPTZ NOT NULL,
    CONSTRAINT calls_status_check CHECK (status IN ('ACTIVE', 'ENDED'))
);

CREATE UNIQUE INDEX IF NOT EXISTS uk_calls_one_active_per_event
    ON calls (event_id)
    WHERE status = 'ACTIVE' AND event_id IS NOT NULL;

CREATE INDEX IF NOT EXISTS idx_calls_group_started ON calls (group_id, started_at DESC);
CREATE INDEX IF NOT EXISTS idx_calls_status ON calls (status);

CREATE TABLE IF NOT EXISTS call_participants (
    call_id UUID NOT NULL,
    user_id UUID NOT NULL,
    invited BOOLEAN NOT NULL DEFAULT FALSE,
    status VARCHAR(20) NOT NULL,
    joined_at TIMESTAMPTZ,
    left_at TIMESTAMPTZ,
    updated_at TIMESTAMPTZ NOT NULL,
    PRIMARY KEY (call_id, user_id),
    CONSTRAINT fk_call_participants_call FOREIGN KEY (call_id) REFERENCES calls(call_id) ON DELETE CASCADE,
    CONSTRAINT call_participants_status_check CHECK (status IN ('INVITED', 'JOINED', 'LEFT', 'MISSED'))
);

CREATE INDEX IF NOT EXISTS idx_call_participants_user ON call_participants (user_id, updated_at DESC);
