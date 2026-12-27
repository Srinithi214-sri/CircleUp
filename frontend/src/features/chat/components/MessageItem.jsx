import { Link } from 'react-router';
import Avatar from '../../groups/components/Avatar.jsx';
import { formatMoney } from '../../groups/format.js';
import { formatMessageTime, normalizeId, normalizePollCounts } from '../chatUtils.js';

const eventDateFormat = new Intl.DateTimeFormat('en-IN', {
  day: 'numeric',
  month: 'long',
  year: 'numeric',
  hour: '2-digit',
  minute: '2-digit',
});

function formatEventDate(iso) {
  const time = Date.parse(iso);
  return time ? eventDateFormat.format(time) : iso || '';
}

const RSVP_OPTIONS = [
  { status: 'YES', label: 'YES', countKey: 'yes' },
  { status: 'NO', label: 'NO', countKey: 'no' },
  { status: 'MAYBE', label: 'MAYBE', countKey: 'maybe' },
];

function EventPollCard({ message, votingEventId, onVoteRsvp, onViewResponses }) {
  const poll = message.poll || {};
  const meta = message.metadata || {};
  const eventId = poll.eventId || message.referenceId;
  const title = poll.title || meta.title || message.content || 'Event';
  const description = poll.description || meta.description || '';
  const location = poll.location || meta.location || '';
  const startDateTime = poll.startDateTime || meta.startDateTime || '';
  const counts = normalizePollCounts(poll.counts);
  const totalVotes = counts.total;
  const myVote = poll.myVote ? String(poll.myVote).toUpperCase() : null;
  const isCancelled = poll.eventStatus === 'CANCELLED';
  const isCompleted = poll.eventStatus === 'COMPLETED';
  const isBusy = Boolean(eventId && votingEventId && normalizeId(votingEventId) === normalizeId(eventId));
  const creator = message.senderUsername || 'Member';

  return (
    <div className="chat-activity chat-poll-card">
      <div className="chat-poll-card__top">
        <span className="chat-activity__tag">Event Poll</span>
        {(isCancelled || isCompleted) && (
          <span className="chat-poll-card__status">{poll.eventStatus}</span>
        )}
      </div>
      <p className="chat-activity__title">{title}</p>
      {description && <p className="chat-poll-card__desc">{description}</p>}
      <div className="chat-activity__details">
        {location && <span>Venue: <strong>{location}</strong></span>}
        {startDateTime && <span>Date: <strong>{formatEventDate(startDateTime)}</strong></span>}
        <span>Created by: <strong>{creator}</strong></span>
      </div>

      <p className="chat-poll-card__prompt">Are you attending?</p>
      <div className="chat-poll-card__bars" role="group" aria-label={`RSVP for ${title}`}>
        {RSVP_OPTIONS.map((option) => {
          const selected = myVote === option.status;
          const count = Number(counts[option.countKey] ?? 0);
          const pct = totalVotes > 0 ? Math.round((count / totalVotes) * 100) : 0;
          return (
            <button
              key={option.status}
              type="button"
              className={`poll-bar poll-bar--${option.status.toLowerCase()}${selected ? ' is-selected' : ''}`}
              aria-pressed={selected}
              disabled={!eventId || isBusy || isCancelled || isCompleted}
              onClick={() => onVoteRsvp?.(eventId, option.status)}
            >
              <span className="poll-bar__track" aria-hidden="true">
                <span className="poll-bar__fill" style={{ width: `${pct}%` }} />
              </span>
              <span className="poll-bar__row">
                <span className="poll-bar__label">
                  {selected && <span className="poll-bar__check" aria-hidden="true">✓ </span>}
                  {option.label}
                </span>
                <span className="poll-bar__count">{count}</span>
              </span>
            </button>
          );
        })}
      </div>

      <div className="chat-poll-card__footer">
        <span className="chat-poll-card__total">
          {totalVotes} {totalVotes === 1 ? 'vote' : 'votes'}
        </span>
        {eventId && (
          <button
            type="button"
            className="chat-poll-card__responses"
            onClick={() => onViewResponses?.(eventId, title)}
          >
            View votes
          </button>
        )}
      </div>
    </div>
  );
}

function ActivityCard({ message, votingEventId, onVoteRsvp, onViewResponses }) {
  const meta = message.metadata || {};
  const groupId = message.groupId;
  const refId = message.referenceId;

  if (message.messageType === 'EXPENSE_ACTIVITY') {
    const amount = meta.amount != null ? formatMoney(Number(meta.amount)) : null;
    const paidBy = meta.paidByName || message.senderUsername || 'Member';
    return (
      <div className="chat-activity">
        <span className="chat-activity__tag">Expense</span>
        <p className="chat-activity__headline">{message.senderUsername || 'Member'} added an expense.</p>
        <p className="chat-activity__title">{meta.title || message.content}</p>
        <div className="chat-activity__details">
          {amount && <span>Amount: <strong>{amount}</strong></span>}
          <span>Paid by: <strong>{paidBy}</strong></span>
        </div>
        {refId && (
          <Link className="chat-activity__btn" to={`/groups/${groupId}/expenses/${refId}`}>
            View Expense
          </Link>
        )}
      </div>
    );
  }

  if (message.messageType === 'SETTLEMENT_ACTIVITY') {
    const amount = meta.amount != null ? formatMoney(Number(meta.amount)) : null;
    return (
      <div className="chat-activity">
        <span className="chat-activity__tag">Settlement</span>
        <p className="chat-activity__headline">{message.content}</p>
        {amount && (
          <div className="chat-activity__details">
            <span>Amount: <strong>{amount}</strong></span>
          </div>
        )}
        <Link className="chat-activity__btn" to={`/groups/${groupId}/expenses/payments`}>
          View Settlement
        </Link>
      </div>
    );
  }

  if (message.messageType === 'EVENT_POLL' || message.messageType === 'EVENT_ACTIVITY') {
    return (
      <EventPollCard
        message={message}
        votingEventId={votingEventId}
        onVoteRsvp={onVoteRsvp}
        onViewResponses={onViewResponses}
      />
    );
  }

  return <div className="chat-msg__text">{message.content}</div>;
}

export default function MessageItem({ message, myId, votingEventId, onVoteRsvp, onViewResponses }) {
  // Written by the app: "Asha joined the circle", "Asha started a call"
  if (message.messageType === 'SYSTEM') {
    return (
      <li className="chat-line">
        {message.content} · <time dateTime={message.createdAt}>{formatMessageTime(message.createdAt)}</time>
      </li>
    );
  }

  const isMine = normalizeId(message.senderId) === normalizeId(myId);
  const isActivity =
    message.messageType === 'EXPENSE_ACTIVITY' ||
    message.messageType === 'SETTLEMENT_ACTIVITY' ||
    message.messageType === 'EVENT_ACTIVITY' ||
    message.messageType === 'EVENT_POLL';

  return (
    <li className={`chat-msg${isMine ? ' chat-msg--mine' : ''}${isActivity ? ' chat-msg--activity' : ''}`}>
      {!isMine && <Avatar name={message.senderUsername || 'Member'} />}
      <div className="chat-msg__bubble">
        {!isMine && <div className="chat-msg__sender">{message.senderUsername || 'Member'}</div>}
        <ActivityCard
          message={message}
          votingEventId={votingEventId}
          onVoteRsvp={onVoteRsvp}
          onViewResponses={onViewResponses}
        />
        <time className="chat-msg__time" dateTime={message.createdAt}>
          {formatMessageTime(message.createdAt)}
        </time>
      </div>
    </li>
  );
}
