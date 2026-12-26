import { useState } from 'react';
import { Link } from 'react-router';
import EventDetailsDialog from '../../events/EventDetailsDialog.jsx';
import PlanEventDialog from '../../events/PlanEventDialog.jsx';
import { ChevronLeftIcon } from '../../groups/components/Icons.jsx';
import { memberCount } from '../../groups/format.js';
import MessageInput from './MessageInput.jsx';
import MessageList from './MessageList.jsx';

const STATUS_LABELS = {
  connected: 'Connected',
  connecting: 'Connecting…',
  reconnecting: 'Reconnecting…',
  offline: 'Offline',
  error: 'Connection issue',
};

export default function ChatWindow({
  group,
  myId,
  messages,
  loadingMessages,
  loadingOlder,
  hasMore,
  connectionStatus,
  error,
  onDismissError,
  onBack,
  onLoadOlder,
  onSend,
  onEventCreated,
  onCreateGroup,
}) {
  const [planEventOpen, setPlanEventOpen] = useState(false);
  const [viewingEventId, setViewingEventId] = useState(null);

  if (!group) {
    return (
      <main className="chat-main">
        <div className="chat-empty">
          <p className="chat-empty__title">Your group chats</p>
          <p>Select a group from the left sidebar to read messages and chat in real time.</p>
          {onCreateGroup && (
            <button type="button" className="pill-button pill-button--large" onClick={onCreateGroup}>
              Create a circle
            </button>
          )}
        </div>
      </main>
    );
  }

  const canSend = connectionStatus === 'connected';

  return (
    <main className="chat-main">
      <header className="chat-header">
        <div className="chat-header__left">
          <button type="button" className="chat-header__back" aria-label="Back to groups" onClick={onBack}>
            <ChevronLeftIcon />
          </button>
          <div className="chat-header__heading">
            <h1 className="chat-header__title">{group.groupName}</h1>
            <div className="chat-header__meta">
              <span>{memberCount(group.memberCount)}</span>
              <span aria-hidden="true">·</span>
              <span className={`chat-status chat-status--${connectionStatus}`}>
                <span className="chat-status__dot" aria-hidden="true" />
                {STATUS_LABELS[connectionStatus] ?? connectionStatus}
              </span>
            </div>
          </div>
        </div>
        <div className="chat-header__actions">
          <Link className="pill-button pill-button--outline" to={`/groups/${group.groupId}`}>
            Details
          </Link>
        </div>
      </header>

      {error && (
        <div className="chat-banner" role="alert">
          <span>{error}</span>
          <button type="button" aria-label="Dismiss error" onClick={onDismissError}>×</button>
        </div>
      )}

      <MessageList
        groupId={group.groupId}
        messages={messages}
        myId={myId}
        loading={loadingMessages}
        loadingOlder={loadingOlder}
        hasMore={hasMore}
        onLoadOlder={onLoadOlder}
        onViewEvent={(eventId) => setViewingEventId(eventId)}
      />

      <MessageInput
        groupId={group.groupId}
        disabled={!canSend}
        onSend={onSend}
        onPlanEvent={() => setPlanEventOpen(true)}
      />

      <PlanEventDialog
        open={planEventOpen}
        onClose={() => setPlanEventOpen(false)}
        groupId={group.groupId}
        onCreated={onEventCreated}
      />

      <EventDetailsDialog
        open={Boolean(viewingEventId)}
        onClose={() => setViewingEventId(null)}
        eventId={viewingEventId}
      />
    </main>
  );
}
