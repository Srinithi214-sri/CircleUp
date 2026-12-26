import { useEffect, useState } from 'react';
import { Link } from 'react-router';
import { CalendarIcon, ReceiptIcon, SettleIcon } from '../../groups/components/Icons.jsx';

/**
 * Chat composer with WhatsApp-style action icons immediately to the left of Send:
 * [ Message Input ] [ Plan Event ] [ Add Expense ] [ Settle Up ] [ Send ]
 */
export default function MessageInput({ groupId, disabled, onSend, onPlanEvent }) {
  const [text, setText] = useState('');

  useEffect(() => {
    setText('');
  }, [groupId]);

  const submit = () => {
    const trimmed = text.trim();
    if (!trimmed || disabled) return;
    const sent = onSend(trimmed);
    if (sent !== false) {
      setText('');
    }
  };

  const handleKeyDown = (event) => {
    if (event.key === 'Enter' && !event.shiftKey) {
      event.preventDefault();
      submit();
    }
  };

  return (
    <form
      className="chat-input"
      onSubmit={(e) => {
        e.preventDefault();
        submit();
      }}
    >
      <label className="sr-only" htmlFor="chat-message-input">Message</label>
      <textarea
        id="chat-message-input"
        className="chat-input__field"
        rows={1}
        placeholder={disabled ? 'Connecting to chat…' : 'Type a message…'}
        value={text}
        onChange={(e) => setText(e.target.value)}
        onKeyDown={handleKeyDown}
        disabled={disabled}
      />

      {groupId && (
        <div className="chat-input__actions" role="group" aria-label="Chat actions">
          <button
            type="button"
            className="chat-input__icon-btn"
            aria-label="Plan an event"
            title="Plan an event"
            onClick={onPlanEvent}
          >
            <CalendarIcon />
          </button>
          <Link
            className="chat-input__icon-btn"
            to={`/groups/${groupId}/expenses/new?from=chat`}
            aria-label="Add expense"
            title="Add expense"
          >
            <ReceiptIcon />
          </Link>
          <Link
            className="chat-input__icon-btn"
            to={`/groups/${groupId}/expenses/settle?from=chat`}
            aria-label="Settle up"
            title="Settle up"
          >
            <SettleIcon />
          </Link>
        </div>
      )}

      <button type="submit" className="chat-input__send" disabled={disabled || !text.trim()}>
        Send
      </button>
    </form>
  );
}
