import { useEffect, useState } from 'react';
import Dialog from '../groups/components/Dialog.jsx';
import { describeError } from '../groups/errors.js';
import { getEvent, getEventOccurrences } from './api.js';

function formatInZone(iso, timeZone) {
  const time = Date.parse(iso);
  if (!time) return iso || '—';
  try {
    return new Intl.DateTimeFormat('en-IN', {
      dateStyle: 'medium',
      timeStyle: 'short',
      timeZone: timeZone || undefined,
      timeZoneName: 'short',
    }).format(time);
  } catch {
    return new Intl.DateTimeFormat('en-IN', { dateStyle: 'medium', timeStyle: 'short' }).format(time);
  }
}

function formatOffset(minutes) {
  if (minutes % 1440 === 0) return `${minutes / 1440}d before`;
  if (minutes % 60 === 0) return `${minutes / 60}h before`;
  return `${minutes}m before`;
}

/** Shows event details including time zone, RSVP deadline, recurrence, and reminders. */
export default function EventDetailsDialog({ open, onClose, eventId }) {
  const [event, setEvent] = useState(null);
  const [occurrences, setOccurrences] = useState([]);
  const [loading, setLoading] = useState(false);
  const [error, setError] = useState('');

  useEffect(() => {
    if (!open || !eventId) return undefined;
    let cancelled = false;
    setLoading(true);
    setError('');
    setEvent(null);
    setOccurrences([]);
    getEvent(eventId)
      .then((data) => {
        if (cancelled) return;
        setEvent(data);
        if (data?.recurrenceRule && data.recurrenceRule !== 'NONE') {
          getEventOccurrences(eventId, 5)
            .then((list) => {
              if (!cancelled && Array.isArray(list)) setOccurrences(list);
            })
            .catch(() => {});
        }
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

  const deadlinePassed = event?.rsvpDeadline && Date.parse(event.rsvpDeadline) <= Date.now();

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
            <dt>Time zone</dt>
            <dd>{event.timeZone || 'UTC'}</dd>
          </div>
          <div>
            <dt>Starts</dt>
            <dd>{formatInZone(event.startDateTime, event.timeZone)}</dd>
          </div>
          <div>
            <dt>Ends</dt>
            <dd>{formatInZone(event.endDateTime, event.timeZone)}</dd>
          </div>
          {event.rsvpDeadline && (
            <div>
              <dt>RSVP deadline</dt>
              <dd>
                {formatInZone(event.rsvpDeadline, event.timeZone)}
                {deadlinePassed ? ' (Closed)' : ''}
              </dd>
            </div>
          )}
          {event.recurrenceRule && event.recurrenceRule !== 'NONE' && (
            <div>
              <dt>Repeats</dt>
              <dd>
                {event.recurrenceRule}
                {event.recurrenceCount ? ` (${event.recurrenceCount} times)` : ''}
              </dd>
            </div>
          )}
          {Array.isArray(event.reminderOffsetsMinutes) && event.reminderOffsetsMinutes.length > 0 && (
            <div>
              <dt>Reminders</dt>
              <dd>{event.reminderOffsetsMinutes.map(formatOffset).join(', ')}</dd>
            </div>
          )}
          {occurrences.length > 1 && (
            <div>
              <dt>Upcoming occurrences</dt>
              <dd>
                <ul style={{ margin: '4px 0 0', paddingLeft: '18px' }}>
                  {occurrences.map((occ) => (
                    <li key={occ.index}>{occ.formattedStart}</li>
                  ))}
                </ul>
              </dd>
            </div>
          )}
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
