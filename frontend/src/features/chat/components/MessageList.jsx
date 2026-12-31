import { useEffect, useRef } from 'react';
import { groupMessagesByDay } from '../chatUtils.js';
import MessageItem from './MessageItem.jsx';

export default function MessageList({
  groupId,
  messages,
  myId,
  members,
  receipts,
  loading,
  loadingOlder,
  hasMore,
  votingEventId,
  activeCallsByEvent,
  eventMetaById,
  nowMs,
  onLoadOlder,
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
  const containerRef = useRef(null);
  const endRef = useRef(null);
  const prevScrollRef = useRef({ groupId: null, count: 0, firstId: null, height: 0, wasNearBottom: true });

  const handleScroll = () => {
    const el = containerRef.current;
    if (!el) return;
    prevScrollRef.current.wasNearBottom = el.scrollHeight - el.scrollTop - el.clientHeight < 120;
  };

  useEffect(() => {
    const el = containerRef.current;
    if (!el) return;
    const prev = prevScrollRef.current;
    const firstId = messages[0]?.id ?? null;

    if (prev.groupId !== groupId && messages.length > 0) {
      el.scrollTop = el.scrollHeight;
    } else if (prev.firstId !== null && firstId !== null && Number(firstId) < Number(prev.firstId)) {
      el.scrollTop = el.scrollHeight - prev.height;
    } else if (messages.length > prev.count && prev.wasNearBottom) {
      endRef.current?.scrollIntoView?.({ behavior: 'smooth' });
    }

    prevScrollRef.current = {
      groupId,
      count: messages.length,
      firstId,
      height: el.scrollHeight,
      wasNearBottom: el.scrollHeight - el.scrollTop - el.clientHeight < 120,
    };
  }, [groupId, messages]);

  if (loading && messages.length === 0) {
    return (
      <div className="chat-empty" role="status">
        <p>Loading conversation…</p>
      </div>
    );
  }

  if (messages.length === 0) {
    return (
      <div className="chat-empty">
        <p className="chat-empty__title">Start the conversation</p>
        <p>No messages in this group yet. Say hello below.</p>
      </div>
    );
  }

  const days = groupMessagesByDay(messages);

  return (
    <div className="chat-messages" ref={containerRef} onScroll={handleScroll}>
      {hasMore && (
        <button
          type="button"
          className="pill-button pill-button--outline chat-messages__more"
          disabled={loadingOlder}
          onClick={onLoadOlder}
        >
          {loadingOlder ? 'Loading…' : 'Load older messages'}
        </button>
      )}
      {days.map((day) => (
        <section key={day.key} className="chat-day" aria-label={day.label || 'Messages'}>
          {day.label && <span className="chat-day__label">{day.label}</span>}
          <ul className="chat-day__list">
            {day.items.map((msg) => (
              <MessageItem
                key={msg.clientMessageId || msg.id}
                message={msg}
                myId={myId}
                members={members}
                receipts={receipts}
                votingEventId={votingEventId}
                activeCallsByEvent={activeCallsByEvent}
                eventMetaById={eventMetaById}
                nowMs={nowMs}
                onVoteRsvp={onVoteRsvp}
                onViewResponses={onViewResponses}
                onEditEvent={onEditEvent}
                onStartEventCall={onStartEventCall}
                onJoinEventCall={onJoinEventCall}
                onReply={onReply}
                onEdit={onEdit}
                onDelete={onDelete}
                onReport={onReport}
              />
            ))}
          </ul>
        </section>
      ))}
      <div ref={endRef} />
    </div>
  );
}
