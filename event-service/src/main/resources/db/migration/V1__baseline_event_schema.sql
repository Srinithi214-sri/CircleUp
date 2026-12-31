CREATE TABLE IF NOT EXISTS events (
    event_id UUID PRIMARY KEY,
    group_id UUID NOT NULL,
    created_by_user_id UUID NOT NULL,
    title VARCHAR(200) NOT NULL,
    description TEXT,
    location VARCHAR(255) NOT NULL,
    start_date_time TIMESTAMPTZ NOT NULL,
    end_date_time TIMESTAMPTZ NOT NULL,
    status VARCHAR(20) NOT NULL,
    version BIGINT NOT NULL DEFAULT 0,
    created_at TIMESTAMPTZ NOT NULL,
    updated_at TIMESTAMPTZ NOT NULL,
    CONSTRAINT events_status_check CHECK (status IN ('SCHEDULED', 'CANCELLED', 'COMPLETED'))
);

CREATE TABLE IF NOT EXISTS event_rsvps (
    rsvp_id UUID PRIMARY KEY,
    event_id UUID NOT NULL,
    user_id UUID NOT NULL,
    status VARCHAR(255) NOT NULL,
    created_at TIMESTAMPTZ NOT NULL,
    updated_at TIMESTAMPTZ NOT NULL,
    CONSTRAINT uk_event_rsvps_event_user UNIQUE (event_id, user_id),
    CONSTRAINT event_rsvps_status_check CHECK (status IN ('YES', 'NO', 'MAYBE')),
    CONSTRAINT fk_event_rsvps_event FOREIGN KEY (event_id) REFERENCES events(event_id) ON DELETE CASCADE
);
