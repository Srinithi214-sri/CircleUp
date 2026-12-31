import { useEffect, useRef, useState } from 'react';
import { Link } from 'react-router';
import { CalendarIcon, ReceiptIcon, SettleIcon } from '../../groups/components/Icons.jsx';
import { uploadPhoto } from '../../media/api.js';

const TYPING_PING_INTERVAL_MS = 2000;
const TYPING_STOP_DELAY_MS = 2500;
const MAX_ATTACHMENTS = 5;

export default function MessageInput({
  groupId,
  disabled,
  replyTo,
  editingMessage,
  onCancelReply,
  onCancelEdit,
  onSend,
  onSaveEdit,
  onTyping,
  onError,
  onPlanEvent,
}) {
  const [text, setText] = useState('');
  const [uploads, setUploads] = useState([]); // [{ id, fileName, contentType, fileSize, hasThumbnail }]
  const [uploading, setUploading] = useState(false);
  const fileInputRef = useRef(null);
  const lastTypingSentRef = useRef(0);
  const stopTimerRef = useRef(null);

  const stopTyping = () => {
    if (stopTimerRef.current) {
      clearTimeout(stopTimerRef.current);
      stopTimerRef.current = null;
    }
    if (lastTypingSentRef.current > 0) {
      lastTypingSentRef.current = 0;
      onTyping?.(false);
    }
  };

  useEffect(() => {
    setText('');
    setUploads([]);
    stopTyping();
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [groupId]);

  useEffect(() => {
    if (editingMessage) {
      setText(editingMessage.content || '');
    } else {
      setText('');
    }
  }, [editingMessage]);

  useEffect(() => () => stopTyping(), []); // eslint-disable-line react-hooks/exhaustive-deps

  const handleTextChange = (e) => {
    const value = e.target.value;
    setText(value);
    if (editingMessage || disabled) return;
    if (!value.trim()) {
      stopTyping();
      return;
    }
    const now = Date.now();
    if (now - lastTypingSentRef.current >= TYPING_PING_INTERVAL_MS) {
      lastTypingSentRef.current = now;
      onTyping?.(true);
    }
    if (stopTimerRef.current) clearTimeout(stopTimerRef.current);
    stopTimerRef.current = setTimeout(() => stopTyping(), TYPING_STOP_DELAY_MS);
  };

  const handlePickFiles = async (e) => {
    const files = Array.from(e.target.files ?? []);
    e.target.value = '';
    if (!files.length || !groupId) return;
    const remaining = MAX_ATTACHMENTS - uploads.length;
    if (remaining <= 0) {
      onError?.(`You can attach up to ${MAX_ATTACHMENTS} images per message.`);
      return;
    }
    setUploading(true);
    try {
      const added = [];
      for (const file of files.slice(0, remaining)) {
        const meta = await uploadPhoto({ file, groupId });
        if (meta?.id) added.push(meta);
      }
      if (added.length) setUploads((prev) => [...prev, ...added]);
    } catch (err) {
      onError?.(err?.message || 'Could not upload image attachment.');
    } finally {
      setUploading(false);
    }
  };

  const submit = async () => {
    const trimmed = text.trim();
    if (disabled || uploading) return;
    if (editingMessage) {
      if (!trimmed) return;
      const ok = await onSaveEdit?.(editingMessage.id, trimmed);
      if (ok !== false) {
        setText('');
        onCancelEdit?.();
      }
      return;
    }
    if (!trimmed && uploads.length === 0) return;
    stopTyping();
    const sent = onSend(trimmed, {
      replyToMessageId: replyTo?.id ?? null,
      attachmentIds: uploads.map((u) => u.id),
      attachmentsMeta: uploads.map((u) => ({
        mediaId: u.id,
        contentType: u.contentType,
        sizeBytes: u.fileSize,
        originalFilename: u.fileName,
        hasThumbnail: Boolean(u.hasThumbnail),
      })),
    });
    if (sent !== false) {
      setText('');
      setUploads([]);
      onCancelReply?.();
    }
  };

  const handleKeyDown = (event) => {
    if (event.key === 'Enter' && !event.shiftKey) {
      event.preventDefault();
      submit();
    } else if (event.key === 'Escape') {
      if (editingMessage) onCancelEdit?.();
      else if (replyTo) onCancelReply?.();
    }
  };

  const canSubmit = !disabled && !uploading && (editingMessage ? Boolean(text.trim()) : Boolean(text.trim() || uploads.length));

  return (
    <div className="chat-composer">
      {editingMessage && (
        <div className="chat-composer__bar">
          <span>Editing message</span>
          <button type="button" aria-label="Cancel edit" onClick={onCancelEdit}>×</button>
        </div>
      )}

      {!editingMessage && replyTo && (
        <div className="chat-composer__bar">
          <span>
            Replying to <strong>{replyTo.senderUsername || 'Member'}</strong>: {replyTo.content?.slice(0, 80)}
          </span>
          <button type="button" aria-label="Cancel reply" onClick={onCancelReply}>×</button>
        </div>
      )}

      {uploads.length > 0 && (
        <div className="chat-composer__chips">
          {uploads.map((item) => (
            <span key={item.id} className="chat-upload-chip">
              <span>{item.fileName}</span>
              <button
                type="button"
                aria-label={`Remove ${item.fileName}`}
                onClick={() => setUploads((prev) => prev.filter((u) => u.id !== item.id))}
              >
                ×
              </button>
            </span>
          ))}
        </div>
      )}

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
          placeholder={disabled ? 'Connecting to chat…' : editingMessage ? 'Edit your message…' : 'Type a message…'}
          value={text}
          onChange={handleTextChange}
          onKeyDown={handleKeyDown}
          disabled={disabled}
        />

        {groupId && !editingMessage && (
          <div className="chat-input__actions" role="group" aria-label="Chat actions">
            <input
              ref={fileInputRef}
              type="file"
              accept="image/jpeg,image/png,image/gif,image/webp"
              multiple
              hidden
              onChange={handlePickFiles}
            />
            <button
              type="button"
              className="chat-input__icon-btn"
              aria-label="Attach image"
              title="Attach image (JPEG, PNG, GIF, WebP)"
              disabled={disabled || uploading}
              onClick={() => fileInputRef.current?.click()}
            >
              <span aria-hidden="true" style={{ fontSize: '18px', fontWeight: 700 }}>+</span>
            </button>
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

        <button type="submit" className="chat-input__send" disabled={!canSubmit}>
          {uploading ? 'Uploading…' : editingMessage ? 'Save' : 'Send'}
        </button>
      </form>
    </div>
  );
}
