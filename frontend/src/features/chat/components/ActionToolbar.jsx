import { Link } from 'react-router';
import { CalendarIcon, ChatIcon, ReceiptIcon, SettleIcon } from '../../groups/components/Icons.jsx';

/**
 * Compact WhatsApp-style horizontal icon toolbar:
 * [Chat] [Plan an Event] [Add Expense] [Settle Up]
 *
 * Preserves existing actions and accessible labels/tooltips across Chat and Circle pages.
 */
export default function ActionToolbar({ groupId, active = 'chat', className = '' }) {
  if (!groupId) return null;
  const base = `/groups/${groupId}`;

  return (
    <nav className={`icon-toolbar${className ? ` ${className}` : ''}`} aria-label="Group actions">
      <Link
        className={`icon-toolbar__btn${active === 'chat' ? ' is-active' : ''}`}
        to={`/chat/${groupId}`}
        aria-label="Chat"
        aria-current={active === 'chat' ? 'page' : undefined}
        title="Chat"
      >
        <ChatIcon />
      </Link>
      <button
        type="button"
        className="icon-toolbar__btn"
        disabled
        aria-label="Plan an event (coming soon)"
        title="Plan an event (coming soon)"
      >
        <CalendarIcon />
      </button>
      <Link
        className="icon-toolbar__btn"
        to={`${base}/expenses/new`}
        aria-label="Add expense"
        title="Add expense"
      >
        <ReceiptIcon />
      </Link>
      <Link
        className="icon-toolbar__btn"
        to={`${base}/expenses/settle`}
        aria-label="Settle up"
        title="Settle up"
      >
        <SettleIcon />
      </Link>
    </nav>
  );
}
