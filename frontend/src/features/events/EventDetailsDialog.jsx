import { useEffect, useState } from 'react';
import Dialog from '../groups/components/Dialog.jsx';
import { describeError } from '../groups/errors.js';
import { getEvent } from './api.js';

const dtFormat = new Intl.DateTimeFormat('en-IN', {
  dateStyle: 'medium',
  timeStyle: 'short',
});

function formatWhen(iso) {
  const time = Date.parse(iso);
  return time ? dtFormat.format(time) : iso || '—';
}

/** Shows event details loaded from Event Service (GET /events/{eventId}). */
export default function EventDetailsDialog({ open, onClose, eventId }) {
  const [event, setEvent] = useState(null);
  const [loading, setLoading] = useState(false);
  const [error, setError] = useState('');

  useEffect(() => {
    if (!open || !eventId) return undefined;
    let cancelled = false;
    setLoading(true);
    setError('');
    setEvent(null);
    getEvent(eventId)
      .then((data) => {
        if (!cancelled) setEvent(data);
      })
      .catch((err) => {
        if (!cancelled) setError(describeError(err));
      })
      .finally(() => {
        if (!cancelled) setLoading(false);
      });
    return () => {
      cancelled = true;
    };
  }, [open, eventId]);

  return (
    <Dialog open={open} onClose={onClose} title={event?.title || 'Event details'}>
      {loading ? (
        <p role="status">Loading event…</p>
      ) : error ? (
        <p className="banner banner--error" role="alert">{error}</p>
      ) : event ? (
        <dl className="event-details">
          <div>
            <dt>Status</dt>
            <dd>{event.status || 'SCHEDULED'}</dd>
          </div>
          <div>
            <dt>Location</dt>
            <dd>{event.location || '—'}</dd>
          </div>
          <div>
            <dt>Starts</dt>
            <dd>{formatWhen(event.startDateTime)}</dd>
          </div>
          <div>
            <dt>Ends</dt>
            <dd>{formatWhen(event.endDateTime)}</dd>
          </div>
          {event.description && (
            <div>
              <dt>Description</dt>
              <dd>{event.description}</dd>
            </div>
          )}
        </dl>
      ) : null}
    </Dialog>
  );
}
