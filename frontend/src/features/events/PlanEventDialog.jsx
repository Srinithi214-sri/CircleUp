import { useEffect, useState } from 'react';
import { describeError } from '../groups/errors.js';
import Dialog from '../groups/components/Dialog.jsx';
import { createEvent } from './api.js';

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
 * Reusable dialog to create a real event in Event Service (POST /groups/{groupId}/events).
 * Invokes onCreated(event) only after the backend saves the event.
 */
export default function PlanEventDialog({ open, onClose, groupId, onCreated }) {
  const [title, setTitle] = useState('');
  const [location, setLocation] = useState('');
  const [description, setDescription] = useState('');
  const [startLocal, setStartLocal] = useState(defaultStartLocal);
  const [endLocal, setEndLocal] = useState(() => defaultEndLocal(defaultStartLocal()));
  const [error, setError] = useState('');
  const [busy, setBusy] = useState(false);

  useEffect(() => {
    if (open) {
      const start = defaultStartLocal();
      setTitle('');
      setLocation('');
      setDescription('');
      setStartLocal(start);
      setEndLocal(defaultEndLocal(start));
      setError('');
      setBusy(false);
    }
  }, [open]);

  const handleSubmit = async (e) => {
    e.preventDefault();
    setError('');
    const trimmedTitle = title.trim();
    const trimmedLocation = location.trim();
    if (!trimmedTitle || !trimmedLocation) {
      setError('Title and location are required.');
      return;
    }
    const startDate = new Date(startLocal);
    const endDate = new Date(endLocal);
    if (Number.isNaN(startDate.getTime()) || Number.isNaN(endDate.getTime())) {
      setError('Please enter valid start and end dates.');
      return;
    }
    if (endDate <= startDate) {
      setError('End time must be after start time.');
      return;
    }

    setBusy(true);
    try {
      const created = await createEvent(groupId, {
        title: trimmedTitle,
        location: trimmedLocation,
        description: description.trim() || undefined,
        startDateTime: startDate.toISOString(),
        endDateTime: endDate.toISOString(),
      });
      await onCreated?.(created);
      onClose?.();
    } catch (err) {
      setError(describeError(err, {
        400: 'Check the event title, location, and times (end must be after start).',
        403: 'Only group members can create events here.',
      }));
    } finally {
      setBusy(false);
    }
  };

  return (
    <Dialog open={open} onClose={onClose} title="Plan an event" description="Create an event for this circle and share it in chat.">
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
          <span className="field__label">Starts</span>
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
          <span className="field__label">Ends</span>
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
            {busy ? 'Creating…' : 'Create event'}
          </button>
        </div>
      </form>
    </Dialog>
  );
}
