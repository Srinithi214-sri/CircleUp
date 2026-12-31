import { useEffect, useState } from 'react';
import Dialog from '../../groups/components/Dialog.jsx';
import { describeError } from '../../groups/errors.js';
import { reportGroupMessage } from '../api.js';

const REASONS = [
  { value: 'HARASSMENT', label: 'Harassment or bullying' },
  { value: 'SPAM', label: 'Spam or scam' },
  { value: 'HATE_SPEECH', label: 'Hate speech' },
  { value: 'VIOLENCE', label: 'Violence or threats' },
  { value: 'NSFW', label: 'Inappropriate content' },
  { value: 'OTHER', label: 'Other' },
];

export default function ReportMessageDialog({ open, onClose, groupId, message, onReported }) {
  const [reason, setReason] = useState('HARASSMENT');
  const [details, setDetails] = useState('');
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState('');

  useEffect(() => {
    if (open) {
      setReason('HARASSMENT');
      setDetails('');
      setError('');
    }
  }, [open]);

  const submit = async (e) => {
    e.preventDefault();
    if (!message?.id || busy) return;
    setBusy(true);
    setError('');
    try {
      await reportGroupMessage(groupId, message.id, {
        reason,
        details: details.trim() || undefined,
      });
      onReported?.();
      onClose?.();
    } catch (err) {
      setError(describeError(err, {
        409: 'You have already reported this message.',
        400: 'You cannot report your own message.',
      }));
    } finally {
      setBusy(false);
    }
  };

  return (
    <Dialog
      open={open}
      onClose={onClose}
      title="Report message"
      description={message?.senderUsername ? `Message from ${message.senderUsername}` : undefined}
    >
      <form className="chat-report-form" onSubmit={submit}>
        {message?.content && (
          <blockquote className="chat-report-form__quote">{message.content}</blockquote>
        )}
        <label className="chat-report-form__label" htmlFor="report-reason">Reason</label>
        <select
          id="report-reason"
          className="chat-report-form__field"
          value={reason}
          onChange={(e) => setReason(e.target.value)}
          disabled={busy}
        >
          {REASONS.map((item) => (
            <option key={item.value} value={item.value}>{item.label}</option>
          ))}
        </select>

        <label className="chat-report-form__label" htmlFor="report-details">Additional details (optional)</label>
        <textarea
          id="report-details"
          className="chat-report-form__field"
          rows={3}
          maxLength={1000}
          placeholder="Add context for moderators…"
          value={details}
          onChange={(e) => setDetails(e.target.value)}
          disabled={busy}
        />

        {error && <p className="chat-report-form__error" role="alert">{error}</p>}

        <div className="chat-report-form__actions">
          <button type="button" className="pill-button pill-button--outline" onClick={onClose} disabled={busy}>
            Cancel
          </button>
          <button type="submit" className="pill-button" disabled={busy}>
            {busy ? 'Submitting…' : 'Submit report'}
          </button>
        </div>
      </form>
    </Dialog>
  );
}
