import { useEffect, useState } from 'react';
import { describeError } from '../groups/errors.js';
import Dialog from '../groups/components/Dialog.jsx';
import { createEvent, getEvent, updateEvent } from './api.js';
import { localDateTimeInZoneToUtcIso, utcIsoToLocalDateTimeInZone } from './timeUtils.js';

export { localDateTimeInZoneToUtcIso, utcIsoToLocalDateTimeInZone };

const COMMON_ZONES = [
  'Asia/Kolkata',
  'UTC',
  'America/New_York',
  'America/Chicago',
  'America/Los_Angeles',
  'Europe/London',
  'Europe/Berlin',
  'Asia/Singapore',
  'Asia/Tokyo',
  'Australia/Sydney',
];

const REMINDER_CHOICES = [
  { minutes: 15, label: '15 min before' },
  { minutes: 60, label: '1 hour before' },
  { minutes: 1440, label: '1 day before' },
];

function browserZone() {
  try {
    return Intl.DateTimeFormat().resolvedOptions().timeZone || 'UTC';
  } catch {
    return 'UTC';
  }
}

function defaultStartLocal() {
  const d = new Date(Date.now() + 24 * 60 * 60 * 1000);
  d.setMinutes(0, 0, 0);
  const pad = (n) => String(n).padStart(2, '0');
  return `${d.getFullYear()}-${pad(d.getMonth() + 1)}-${pad(d.getDate())}T${pad(d.getHours())}:${pad(d.getMinutes())}`;
}

function defaultEndLocal(startLocal) {
  const d = new Date(startLocal);
  if (Number.isNaN(d.getTime())) return '';
  d.setHours(d.getHours() + 2);
  const pad = (n) => String(n).padStart(2, '0');
  return `${d.getFullYear()}-${pad(d.getMonth() + 1)}-${pad(d.getDate())}T${pad(d.getHours())}:${pad(d.getMinutes())}`;
}

/**
 * Create or Edit dialog for events.
 * When `eventId` is provided, loads the latest event from backend, pre-fills every field,
 * and submits via PUT /api/events/{eventId} (creator only).
 */
export default function PlanEventDialog({ open, onClose, groupId, eventId = null, onCreated, onUpdated }) {
  const isEdit = Boolean(eventId);
  const detectedZone = browserZone();
  const [title, setTitle] = useState('');
  const [location, setLocation] = useState('');
  const [description, setDescription] = useState('');
  const [timeZone, setTimeZone] = useState(detectedZone);
  const [startLocal, setStartLocal] = useState(defaultStartLocal);
  const [endLocal, setEndLocal] = useState(() => defaultEndLocal(defaultStartLocal()));
  const [rsvpDeadlineLocal, setRsvpDeadlineLocal] = useState('');
  const [recurrenceRule, setRecurrenceRule] = useState('NONE');
  const [recurrenceCount, setRecurrenceCount] = useState(4);
  const [reminders, setReminders] = useState([60, 1440]);
  const [loading, setLoading] = useState(false);
  const [error, setError] = useState('');
  const [busy, setBusy] = useState(false);

  const zoneOptions = COMMON_ZONES.includes(timeZone)
    ? (COMMON_ZONES.includes(detectedZone) ? COMMON_ZONES : [detectedZone, ...COMMON_ZONES])
    : [timeZone, ...COMMON_ZONES];

  useEffect(() => {
    if (!open) return undefined;
    let cancelled = false;
    setError('');
    setBusy(false);

    if (eventId) {
      setLoading(true);
      getEvent(eventId)
        .then((ev) => {
          if (cancelled || !ev) return;
          const tz = ev.timeZone || 'UTC';
          setTitle(ev.title || '');
          setLocation(ev.location || '');
          setDescription(ev.description || '');
          setTimeZone(tz);
          setStartLocal(utcIsoToLocalDateTimeInZone(ev.startDateTime, tz));
          setEndLocal(utcIsoToLocalDateTimeInZone(ev.endDateTime, tz));
          setRsvpDeadlineLocal(ev.rsvpDeadline ? utcIsoToLocalDateTimeInZone(ev.rsvpDeadline, tz) : '');
          setRecurrenceRule(ev.recurrenceRule || 'NONE');
          setRecurrenceCount(ev.recurrenceCount || 4);
          setReminders(Array.isArray(ev.reminderOffsetsMinutes) ? ev.reminderOffsetsMinutes : []);
        })
        .catch((err) => {
          if (!cancelled) setError(describeError(err, { 403: 'Only the event creator can edit this event.' }));
        })
        .finally(() => {
          if (!cancelled) setLoading(false);
        });
      return () => {
        cancelled = true;
      };
    }

    const start = defaultStartLocal();
    setLoading(false);
    setTitle('');
    setLocation('');
    setDescription('');
    setTimeZone(browserZone());
    setStartLocal(start);
    setEndLocal(defaultEndLocal(start));
    setRsvpDeadlineLocal('');
    setRecurrenceRule('NONE');
    setRecurrenceCount(4);
    setReminders([60, 1440]);
    return undefined;
  }, [open, eventId]);

  const toggleReminder = (minutes) => {
    setReminders((prev) =>
      prev.includes(minutes) ? prev.filter((m) => m !== minutes) : [...prev, minutes].sort((a, b) => a - b),
    );
  };

  const handleSubmit = async (e) => {
    e.preventDefault();
    setError('');
    const trimmedTitle = title.trim();
    const trimmedLocation = location.trim();
    if (!trimmedTitle || !trimmedLocation) {
      setError('Title and location are required.');
      return;
    }
    const startIso = localDateTimeInZoneToUtcIso(startLocal, timeZone);
    const endIso = localDateTimeInZoneToUtcIso(endLocal, timeZone);
    if (!startIso || !endIso) {
      setError('Please enter valid start and end dates.');
      return;
    }
    if (Date.parse(endIso) <= Date.parse(startIso)) {
      setError('End time must be after start time.');
      return;
    }
    let deadlineIso = null;
    if (rsvpDeadlineLocal) {
      deadlineIso = localDateTimeInZoneToUtcIso(rsvpDeadlineLocal, timeZone);
      if (!deadlineIso || Date.parse(deadlineIso) > Date.parse(startIso)) {
        setError('RSVP deadline must be at or before the event start time.');
        return;
      }
    }

    const payload = {
      title: trimmedTitle,
      location: trimmedLocation,
      description: description.trim() || undefined,
      timeZone,
      startDateTime: startIso,
      endDateTime: endIso,
      rsvpDeadline: deadlineIso ?? undefined,
      recurrenceRule,
      recurrenceCount: recurrenceRule === 'NONE' ? undefined : Number(recurrenceCount) || 4,
      reminderOffsetsMinutes: reminders,
    };

    setBusy(true);
    try {
      if (isEdit) {
        const updated = await updateEvent(eventId, payload);
        await onUpdated?.(updated);
      } else {
        const created = await createEvent(groupId, payload);
        await onCreated?.(created);
      }
      onClose?.();
    } catch (err) {
      setError(describeError(err, {
        400: 'Check the event details, time zone, deadline, and times.',
        403: isEdit ? 'Only the event creator can edit this event.' : 'Only group members can create events here.',
        409: 'This event can no longer be edited.',
      }));
    } finally {
      setBusy(false);
    }
  };

  return (
    <Dialog
      open={open}
      onClose={onClose}
      title={isEdit ? 'Edit event' : 'Plan an event'}
      description={isEdit ? 'Update the details. Existing RSVPs are kept.' : 'Create an event for this circle and share it in chat.'}
    >
      {loading ? (
        <p role="status">Loading event…</p>
      ) : (
        <form className="dialog__form" onSubmit={handleSubmit}>
          {error && <p className="banner banner--error" role="alert">{error}</p>}

          <label className="field">
            <span className="field__label">Event title</span>
            <input
              className="field__input"
              type="text"
              maxLength={200}
              required
              placeholder="Weekend Trek"
              value={title}
              onChange={(e) => setTitle(e.target.value)}
              disabled={busy}
            />
          </label>

          <label className="field">
            <span className="field__label">Location</span>
            <input
              className="field__input"
              type="text"
              maxLength={255}
              required
              placeholder="Nandi Hills"
              value={location}
              onChange={(e) => setLocation(e.target.value)}
              disabled={busy}
            />
          </label>

          <label className="field">
            <span className="field__label">Time zone</span>
            <select
              className="field__input"
              value={timeZone}
              onChange={(e) => setTimeZone(e.target.value)}
              disabled={busy}
            >
              {zoneOptions.map((z) => (
                <option key={z} value={z}>{z}</option>
              ))}
            </select>
          </label>

          <label className="field">
            <span className="field__label">Starts ({timeZone})</span>
            <input
              className="field__input"
              type="datetime-local"
              required
              value={startLocal}
              onChange={(e) => setStartLocal(e.target.value)}
              disabled={busy}
            />
          </label>

          <label className="field">
            <span className="field__label">Ends ({timeZone})</span>
            <input
              className="field__input"
              type="datetime-local"
              required
              value={endLocal}
              onChange={(e) => setEndLocal(e.target.value)}
              disabled={busy}
            />
          </label>

          <label className="field">
            <span className="field__label">RSVP deadline (optional)</span>
            <input
              className="field__input"
              type="datetime-local"
              value={rsvpDeadlineLocal}
              onChange={(e) => setRsvpDeadlineLocal(e.target.value)}
              disabled={busy}
            />
          </label>

          <label className="field">
            <span className="field__label">Repeats</span>
            <select
              className="field__input"
              value={recurrenceRule}
              onChange={(e) => setRecurrenceRule(e.target.value)}
              disabled={busy}
            >
              <option value="NONE">Does not repeat</option>
              <option value="DAILY">Daily</option>
              <option value="WEEKLY">Weekly</option>
              <option value="MONTHLY">Monthly</option>
            </select>
          </label>

          {recurrenceRule !== 'NONE' && (
            <label className="field">
              <span className="field__label">Number of occurrences</span>
              <input
                className="field__input"
                type="number"
                min={1}
                max={52}
                value={recurrenceCount}
                onChange={(e) => setRecurrenceCount(e.target.value)}
                disabled={busy}
              />
            </label>
          )}

          <fieldset className="field" style={{ border: 0, padding: 0, margin: 0 }}>
            <legend className="field__label">Reminders</legend>
            <div style={{ display: 'flex', flexWrap: 'wrap', gap: '10px', marginTop: '4px' }}>
              {REMINDER_CHOICES.map((item) => (
                <label key={item.minutes} style={{ display: 'inline-flex', alignItems: 'center', gap: '5px', fontSize: '13px' }}>
                  <input
                    type="checkbox"
                    checked={reminders.includes(item.minutes)}
                    onChange={() => toggleReminder(item.minutes)}
                    disabled={busy}
                  />
                  {item.label}
                </label>
              ))}
            </div>
          </fieldset>

          <label className="field">
            <span className="field__label">Description (optional)</span>
            <textarea
              className="field__input"
              rows={2}
              maxLength={5000}
              placeholder="Any notes for the group…"
              value={description}
              onChange={(e) => setDescription(e.target.value)}
              disabled={busy}
            />
          </label>

          <div className="dialog__actions">
            <button type="button" className="pill-button pill-button--outline" onClick={onClose} disabled={busy}>
              Cancel
            </button>
            <button type="submit" className="pill-button" disabled={busy}>
              {busy ? (isEdit ? 'Saving…' : 'Creating…') : (isEdit ? 'Save changes' : 'Create event')}
            </button>
          </div>
        </form>
      )}
    </Dialog>
  );
}
