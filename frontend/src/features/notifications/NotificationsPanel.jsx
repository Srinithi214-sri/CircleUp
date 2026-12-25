import { Link } from 'react-router';
import Dialog from '../groups/components/Dialog.jsx';
import { describeError } from '../groups/errors.js';
import { lower } from '../groups/format.js';

const shortDate = new Intl.DateTimeFormat('en-GB', { day: 'numeric', month: 'short' });

/** "Just now", "5 min ago", "3 h ago", "Yesterday", then "21 Dec". */
export function timeAgo(iso, now = Date.now()) {
  const time = Date.parse(iso);
  if (!time) return '';
  const seconds = Math.max(0, (now - time) / 1000);
  if (seconds < 60) return 'Just now';
  if (seconds < 3600) return `${Math.floor(seconds / 60)} min ago`;
  if (seconds < 86400) return `${Math.floor(seconds / 3600)} h ago`;
  if (seconds < 2 * 86400) return 'Yesterday';
  return shortDate.format(time);
}

// Where a notification takes you: the expense itself, the circle's payment history for a payment,
// or the circle for anything else (events, for now)
function linkFor(notification) {
  const circle = `/groups/${notification.groupId}`;
  if (notification.type === 'EXPENSE' && notification.referenceId) {
    return `${circle}/expenses/${notification.referenceId}`;
  }
  if (notification.type === 'PAYMENT') {
    return `${circle}/expenses/payments`;
  }
  return circle;
}

// The bell's panel: slides in from the right like the members panel. Opening one marks it as read.
export default function NotificationsPanel({ open, onClose, notifications, circles }) {
  const { items, error, status, unread, reload, markRead } = notifications;
  const names = new Map((circles?.items ?? []).map((c) => [lower(c.groupId), c.groupName]));

  return (
    <Dialog
      open={open}
      onClose={onClose}
      title={unread > 0 ? `Notifications · ${unread} new` : 'Notifications'}
      variant="sheet"
    >
      {error ? (
        <div className="notes__state" role="alert">
          <p>{describeError(error)}</p>
          <button type="button" className="pill-button" onClick={reload}>Try again</button>
        </div>
      ) : !items ? (
        <p className="notes__state" role="status">Loading notifications…</p>
      ) : items.length === 0 ? (
        <div className="notes__state">
          <p className="notes__empty-title">No notifications yet</p>
          <p>When someone adds an expense you're part of, or a payment to or from you is marked as paid, it shows up here.</p>
        </div>
      ) : (
        <ul className="notes">
          {items.map((n) => (
            <li key={n.id}>
              <Link
                className={`note${n.read ? '' : ' note--unread'}`}
                to={linkFor(n)}
                onClick={() => {
                  markRead(n);
                  onClose();
                }}
              >
                <span className="note__dot" aria-hidden="true" />
                <span className="note__text">
                  <span className="note__message">
                    {!n.read && <span className="sr-only">New: </span>}
                    {n.message}
                  </span>
                  <span className="note__meta">
                    {names.get(lower(n.groupId)) ?? 'A circle you left'} · {timeAgo(n.createdAt)}
                  </span>
                </span>
              </Link>
            </li>
          ))}
        </ul>
      )}

      {status === 'offline' && items && (
        <p className="notes__offline" role="status">
          Live updates are paused while we reconnect. Anything new still shows up here.
        </p>
      )}
    </Dialog>
  );
}
