import { useEffect, useState } from 'react';
import Dialog from '../groups/components/Dialog.jsx';
import { describeError } from '../groups/errors.js';
import { lower } from '../groups/format.js';
import { getEventPoll } from './api.js';

/**
 * Displays who voted YES, NO, and MAYBE for an event poll using live Event Service data.
 */
export default function EventPollResponsesDialog({ open, onClose, eventId, title, members = [], myId }) {
  const [poll, setPoll] = useState(null);
  const [loading, setLoading] = useState(false);
  const [error, setError] = useState('');

  useEffect(() => {
    if (!open || !eventId) return undefined;
    let cancelled = false;
    setLoading(true);
    setError('');
    setPoll(null);
    getEventPoll(eventId)
      .then((data) => {
        if (!cancelled) setPoll(data);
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

  const nameMap = new Map((members ?? []).map((m) => [lower(m.userId), m.name || 'A member']));
  const resolveName = (userId) => {
    const id = lower(userId);
    if (myId && id === lower(myId)) {
      return nameMap.get(id) ? `${nameMap.get(id)} (you)` : 'You';
    }
    return nameMap.get(id) || 'Former member';
  };

  const sections = poll
    ? [
        { key: 'yes', label: 'Yes', items: poll.yes ?? [] },
        { key: 'no', label: 'No', items: poll.no ?? [] },
        { key: 'maybe', label: 'Maybe', items: poll.maybe ?? [] },
      ]
    : [];

  return (
    <Dialog open={open} onClose={onClose} title={title ? `Responses · ${title}` : 'Poll responses'}>
      {loading ? (
        <p role="status">Loading responses…</p>
      ) : error ? (
        <p className="banner banner--error" role="alert">{error}</p>
      ) : poll ? (
        <div className="poll-responses">
          <p className="poll-responses__total">
            Total votes: <strong>{poll.summary?.totalResponses ?? poll.summary?.total ?? (
              (poll.yes?.length ?? 0) + (poll.no?.length ?? 0) + (poll.maybe?.length ?? 0)
            )}</strong>
          </p>
          {sections.map((section) => (
            <section key={section.key} className="poll-responses__group">
              <h3 className="poll-responses__heading">
                {section.label} ({section.items.length})
              </h3>
              {section.items.length === 0 ? (
                <p className="poll-responses__empty">No responses yet.</p>
              ) : (
                <ul className="poll-responses__list">
                  {section.items.map((r) => (
                    <li key={`${section.key}-${r.userId}`}>{resolveName(r.userId)}</li>
                  ))}
                </ul>
              )}
            </section>
          ))}
        </div>
      ) : null}
    </Dialog>
  );
}
