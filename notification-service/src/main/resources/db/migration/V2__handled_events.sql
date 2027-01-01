-- Which group events have been dealt with. An event can arrive twice (when it is tried again after a problem),
-- and nobody should be told "Ravi joined Trip" twice. Saved together with the notifications themselves.
CREATE TABLE handled_events (
    event_key  varchar(100) PRIMARY KEY,
    handled_at timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX idx_handled_events_handled_at ON handled_events (handled_at);

-- For the bell's number and for marking a whole circle as read: only unread rows, so it stays small
CREATE INDEX idx_notifications_unread ON notifications (recipient_id, group_id) WHERE NOT is_read;
-- For deleting a deleted group's notifications, and the nightly clean-up of old ones
CREATE INDEX idx_notifications_group ON notifications (group_id);
CREATE INDEX idx_notifications_created_at ON notifications (created_at);
