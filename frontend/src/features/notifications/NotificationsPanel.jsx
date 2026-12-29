import { useState } from 'react';
import { Link } from 'react-router';
import Dialog from '../groups/components/Dialog.jsx';
import { describeError } from '../groups/errors.js';
import { lower } from '../groups/format.js';
import { useAction } from '../groups/hooks.js';
import NotificationSettings from './NotificationSettings.jsx';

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

// Where a notification takes you: group chat for chat/event notifications, the expense itself,
// or the circle's payment history for a payment. Keep public/sw.js the same.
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
export default function NotificationsPanel({ open, onClose, token, notifications, circles }) {
  const { items, error, status, unread, reload, markRead, markAllRead, isMuted } = notifications;
  const [settingsOpen, setSettingsOpen] = useState(false);
  const readAll = useAction();
  const names = new Map((circles?.items ?? []).map((c) => [lower(c.groupId), c.groupName]));

  return (
    <Dialog
      open={open}
      onClose={() => {
        setSettingsOpen(false);
        onClose();
      }}
      title={settingsOpen ? 'Notification settings' : unread > 0 ? `Notifications · ${unread} new` : 'Notifications'}
      variant="sheet"
    >
      <div className="notes__toolbar">
        {!settingsOpen && items?.some((n) => !n.read) && (
          <button
            type="button"
            className="pill-button pill-button--outline"
            disabled={readAll.busy}
            onClick={() => readAll.run(markAllRead)}
          >
            Mark all as read
          </button>
        )}
        <button type="button" className="pill-button pill-button--outline" onClick={() => setSettingsOpen((o) => !o)}>
          {settingsOpen ? 'Back to notifications' : 'Settings'}
        </button>
      </div>
      {!settingsOpen && readAll.error && (
        <p className="banner banner--error" role="alert">{describeError(readAll.error)}</p>
      )}

      {settingsOpen ? (
        <NotificationSettings token={token} notifications={notifications} circles={circles} />
      ) : error ? (
        <div className="notes__state" role="alert">
          <p>{describeError(error)}</p>
          <button type="button" className="pill-button" onClick={reload}>Try again</button>
        </div>
      ) : !items ? (
        <p className="notes__state" role="status">Loading notifications…</p>
      ) : items.length === 0 ? (
        <div className="notes__state">
          <p className="notes__empty-title">No notifications yet</p>
          <p>New messages, events, expenses, payments and changes to your circles show up here.</p>
        </div>
      ) : (
        <ul className="notes">
          {items.map((n) => (
            <li key={n.id}>
              <Link
                className={`note${n.read ? '' : ' note--unread'}`}
                to={n.type === 'GROUP' && circles && !names.has(lower(n.groupId)) ? '/dashboard' : linkFor(n)}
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
                    {names.get(lower(n.groupId)) ?? 'A circle you’re no longer in'}{isMuted(n.groupId) && ' (muted)'} · {timeAgo(n.createdAt)}
                  </span>
                </span>
              </Link>
            </li>
          ))}
        </ul>
      )}

      {status === 'offline' && items && !settingsOpen && (
        <p className="notes__offline" role="status">
          Live updates are paused while we reconnect. Anything new still shows up here.
        </p>
      )}
    </Dialog>
  );
}
