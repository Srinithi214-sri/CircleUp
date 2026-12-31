-- Circle calls used to live in this service's memory; now they are rows in "calls" too, without an event_id.
CREATE UNIQUE INDEX uk_calls_one_active_per_circle
    ON calls (group_id)
    WHERE status = 'ACTIVE' AND event_id IS NULL;

-- True until the LiveKit room is closed for good, so closing it can be tried again when LiveKit does not answer
ALTER TABLE calls ADD COLUMN room_open BOOLEAN NOT NULL DEFAULT TRUE;
UPDATE calls SET room_open = FALSE WHERE status = 'ENDED';
CREATE INDEX idx_calls_room_open ON calls (ended_at) WHERE room_open AND status = 'ENDED';
CREATE UNIQUE INDEX uk_calls_active_room ON calls (room_name) WHERE status = 'ACTIVE';

-- Someone who asked to join has until this moment to appear in the room (used to be in memory)
ALTER TABLE call_participants ADD COLUMN connecting_until TIMESTAMPTZ;
-- Taken out of the circle during the call: may not come back into the room
ALTER TABLE call_participants ADD COLUMN removed BOOLEAN NOT NULL DEFAULT FALSE;

-- Who was in the circle when the call started. Answers "which calls are going on in my circles?" without
-- asking other services about every call in the app. Emptied when the call ends.
CREATE TABLE call_audience (
    call_id UUID NOT NULL REFERENCES calls (call_id) ON DELETE CASCADE,
    user_id UUID NOT NULL,
    PRIMARY KEY (user_id, call_id)
);
CREATE INDEX idx_call_audience_call ON call_audience (call_id);
INSERT INTO call_audience (call_id, user_id)
SELECT p.call_id, p.user_id FROM call_participants p JOIN calls c USING (call_id) WHERE c.status = 'ACTIVE';
