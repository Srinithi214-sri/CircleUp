import { Link } from 'react-router';
import { resolveEventCallAction } from '../../calls/activeCalls.js';
import Avatar from '../../groups/components/Avatar.jsx';
import { formatMoney } from '../../groups/format.js';
import {
  TOMBSTONE_TEXT,
  computeMessageDeliveryStatus,
  formatMessageTime,
  normalizeId,
  normalizePollCounts,
} from '../chatUtils.js';
import AttachmentThumb from './AttachmentThumb.jsx';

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

const DELIVERY_TITLES = {
  sending: 'Sending…',
  saved: 'Sent to server',
  delivered: 'Delivered to everyone',
  read: 'Read by everyone',
};

function DeliveryTick({ status }) {
  if (status === 'sending') {
    return (
      <svg className="chat-tick" viewBox="0 0 16 16" width="14" height="14" aria-hidden="true">
        <circle cx="8" cy="8" r="6" fill="none" stroke="currentColor" strokeWidth="1.5" />
        <path d="M8 4.8V8l2.2 1.4" fill="none" stroke="currentColor" strokeWidth="1.5" strokeLinecap="round" strokeLinejoin="round" />
      </svg>
    );
  }
  if (status === 'saved') {
    return (
      <svg className="chat-tick" viewBox="0 0 16 16" width="15" height="15" aria-hidden="true">
        <path d="M3 8.5l3 3 7-7" fill="none" stroke="currentColor" strokeWidth="1.9" strokeLinecap="round" strokeLinejoin="round" />
      </svg>
    );
  }
  // delivered (grey double tick) & read (blue double tick)
  return (
    <svg className="chat-tick" viewBox="0 0 21 16" width="18" height="15" aria-hidden="true">
      <path d="M1.5 8.5l3 3 6.5-7" fill="none" stroke="currentColor" strokeWidth={status === 'read' ? '2.1' : '1.9'} strokeLinecap="round" strokeLinejoin="round" />
      <path d="M7.5 8.5l3 3 6.5-7" fill="none" stroke="currentColor" strokeWidth={status === 'read' ? '2.1' : '1.9'} strokeLinecap="round" strokeLinejoin="round" />
    </svg>
  );
}

function EventPollCard({
  message,
  myId,
  votingEventId,
  activeCall,
  eventMeta,
  nowMs,
  onVoteRsvp,
  onViewResponses,
  onEditEvent,
  onStartEventCall,
  onJoinEventCall,
}) {
  const poll = message.poll || {};
  const meta = message.metadata || {};
  const eventId = poll.eventId || message.referenceId;
  const title = poll.title || meta.title || message.content || 'Event';
  const description = poll.description || meta.description || '';
  const location = poll.location || meta.location || '';
  const startDateTime = poll.startDateTime || eventMeta?.startDateTime || meta.startDateTime || '';
  const reminderOffsetsMinutes = eventMeta?.reminderOffsetsMinutes ?? meta.reminderOffsetsMinutes ?? null;
  const reminderReached = Boolean(eventMeta?.reminderReached);
  const counts = normalizePollCounts(poll.counts);
  const totalVotes = counts.total;
  const myVote = poll.myVote ? String(poll.myVote).toUpperCase() : null;
  const isCancelled = poll.eventStatus === 'CANCELLED';
  const isCompleted = poll.eventStatus === 'COMPLETED';
  const isBusy = Boolean(eventId && votingEventId && normalizeId(votingEventId) === normalizeId(eventId));
  const creator = message.senderUsername || 'Member';
  const isCreator = Boolean(myId && message.senderId && normalizeId(message.senderId) === normalizeId(myId));
  const callAction = resolveEventCallAction({
    eventId,
    myVote,
    isCreator,
    activeCall,
    isCancelled,
    isCompleted,
    startDateTime,
    reminderOffsetsMinutes,
    reminderReached,
    nowMs,
  });

  return (
    <div className="chat-activity chat-poll-card">
      <div className="chat-poll-card__top">
        <span className="chat-activity__tag">Event Poll</span>
        <div style={{ display: 'inline-flex', alignItems: 'center', gap: '6px' }}>
          {(isCancelled || isCompleted) && (
            <span className="chat-poll-card__status">{poll.eventStatus}</span>
          )}
          {isCreator && eventId && !isCancelled && !isCompleted && (
            <button
              type="button"
              className="chat-poll-card__responses"
              onClick={() => onEditEvent?.(eventId)}
            >
              Edit
            </button>
          )}
        </div>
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
        <div style={{ display: 'inline-flex', alignItems: 'center', gap: '10px' }}>
          {callAction?.mode === 'join' && (
            <button
              type="button"
              className="chat-activity__btn chat-activity__btn--call"
              onClick={() => onJoinEventCall?.(callAction.callId)}
            >
              <span className="chat-live-dot" aria-hidden="true" />
              {callAction.label}
            </button>
          )}
          {callAction?.mode === 'start' && (
            <button
              type="button"
              className="chat-activity__btn chat-activity__btn--call"
              onClick={() => onStartEventCall?.(callAction.eventId)}
            >
              {callAction.label}
            </button>
          )}
          {callAction?.mode === 'locked' && (
            <span className="chat-poll-card__call-lock" title="Start call unlocks when the reminder time is reached">
              Call opens {formatEventDate(new Date(callAction.opensAt).toISOString())}
            </span>
          )}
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
    </div>
  );
}

function ActivityCard({
  message,
  myId,
  votingEventId,
  activeCallsByEvent,
  eventMetaById,
  nowMs,
  onVoteRsvp,
  onViewResponses,
  onEditEvent,
  onStartEventCall,
  onJoinEventCall,
}) {
  const meta = message.metadata || {};
  const groupId = message.groupId;
  const refId = message.referenceId;

  if (message.messageType === 'EXPENSE_ACTIVITY' && meta.expenseDeleted) {
    return (
      <div className="chat-activity">
        <span className="chat-activity__tag">Expense</span>
        <p className="chat-activity__headline">This expense was deleted.</p>
      </div>
    );
  }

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
    const eid = message.poll?.eventId || message.referenceId;
    const key = eid ? normalizeId(eid) : null;
    const activeCall = key ? activeCallsByEvent?.[key] ?? null : null;
    const eventMeta = key ? eventMetaById?.[key] ?? null : null;
    return (
      <EventPollCard
        message={message}
        myId={myId}
        votingEventId={votingEventId}
        activeCall={activeCall}
        eventMeta={eventMeta}
        nowMs={nowMs}
        onVoteRsvp={onVoteRsvp}
        onViewResponses={onViewResponses}
        onEditEvent={onEditEvent}
        onStartEventCall={onStartEventCall}
        onJoinEventCall={onJoinEventCall}
      />
    );
  }

  return message.content ? <div className="chat-msg__text">{message.content}</div> : null;
}

export default function MessageItem({
  message,
  myId,
  members,
  receipts,
  votingEventId,
  activeCallsByEvent,
  eventMetaById,
  nowMs,
  onVoteRsvp,
  onViewResponses,
  onEditEvent,
  onStartEventCall,
  onJoinEventCall,
  onReply,
  onEdit,
  onDelete,
  onReport,
}) {
  if (message.messageType === 'SYSTEM') {
    return (
      <li className="chat-line">
        {message.content} · <time dateTime={message.createdAt}>{formatMessageTime(message.createdAt)}</time>
      </li>
    );
  }

  const isMine = normalizeId(message.senderId) === normalizeId(myId);
  const isDeleted = Boolean(message.deleted);
  const isActivity =
    !isDeleted && (
      message.messageType === 'EXPENSE_ACTIVITY' ||
      message.messageType === 'SETTLEMENT_ACTIVITY' ||
      message.messageType === 'EVENT_ACTIVITY' ||
      message.messageType === 'EVENT_POLL'
    );
  const canEdit = isMine && !isDeleted && !message._optimistic
    && (message.messageType === 'TEXT' || message.messageType === 'ATTACHMENT');
  const canDelete = isMine && !isDeleted && !message._optimistic;
  const canReport = !isMine && !isDeleted && !message._optimistic;
  const canReply = !isDeleted && !message._optimistic;
  const deliveryStatus = isMine ? computeMessageDeliveryStatus(message, receipts, myId, members) : null;
  const attachments = !isDeleted && Array.isArray(message.attachments) ? message.attachments : [];

  return (
    <li className={`chat-msg${isMine ? ' chat-msg--mine' : ''}${isActivity ? ' chat-msg--activity' : ''}${isDeleted ? ' chat-msg--deleted' : ''}`}>
      {!isMine && <Avatar name={message.senderUsername || 'Member'} />}
      <div className="chat-msg__bubble">
        {!isMine && <div className="chat-msg__sender">{message.senderUsername || 'Member'}</div>}

        {message.replyTo && (
          <div className="chat-reply-quote">
            <span className="chat-reply-quote__author">{message.replyTo.senderUsername || 'Member'}</span>
            <span className="chat-reply-quote__text">
              {message.replyTo.deleted ? TOMBSTONE_TEXT : message.replyTo.contentPreview}
            </span>
          </div>
        )}

        {isDeleted ? (
          <div className="chat-msg__tombstone">{TOMBSTONE_TEXT}</div>
        ) : (
          <>
            {attachments.length > 0 && (
              <div className="chat-attachments">
                {attachments.map((att) => (
                  <AttachmentThumb key={att.mediaId} attachment={att} />
                ))}
              </div>
            )}
            <ActivityCard
              message={message}
              myId={myId}
              votingEventId={votingEventId}
              activeCallsByEvent={activeCallsByEvent}
              eventMetaById={eventMetaById}
              nowMs={nowMs}
              onVoteRsvp={onVoteRsvp}
              onViewResponses={onViewResponses}
              onEditEvent={onEditEvent}
              onStartEventCall={onStartEventCall}
              onJoinEventCall={onJoinEventCall}
            />
          </>
        )}

        <div className="chat-msg__footer">
          <time className="chat-msg__time" dateTime={message.createdAt}>
            {message.editedAt && !isDeleted && <span className="chat-msg__edited">(edited) </span>}
            {formatMessageTime(message.createdAt)}
          </time>
          {deliveryStatus && (
            <span
              className={`chat-msg__status chat-msg__status--${deliveryStatus}`}
              data-status={deliveryStatus}
              title={DELIVERY_TITLES[deliveryStatus]}
              aria-label={`Message status: ${DELIVERY_TITLES[deliveryStatus]}`}
            >
              <DeliveryTick status={deliveryStatus} />
            </span>
          )}
        </div>

        {(canReply || canEdit || canDelete || canReport) && (
          <div className="chat-msg__actions" role="group" aria-label="Message actions">
            {canReply && (
              <button type="button" className="chat-msg__action" onClick={() => onReply?.(message)}>
                Reply
              </button>
            )}
            {canEdit && (
              <button type="button" className="chat-msg__action" onClick={() => onEdit?.(message)}>
                Edit
              </button>
            )}
            {canDelete && (
              <button type="button" className="chat-msg__action chat-msg__action--danger" onClick={() => onDelete?.(message)}>
                Delete
              </button>
            )}
            {canReport && (
              <button type="button" className="chat-msg__action chat-msg__action--danger" onClick={() => onReport?.(message)}>
                Report
              </button>
            )}
          </div>
        )}
      </div>
    </li>
  );
}
