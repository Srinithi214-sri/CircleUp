import { useState } from 'react';
import { Link, NavLink } from 'react-router';
import {
  countUnreadGroups,
  formatSidebarTime,
  latestPreviewText,
  sortCirclesByLatestMessage,
} from '../../chat/chatUtils.js';
import { lower, memberCount, ROLE_LABELS } from '../format.js';
import Avatar from './Avatar.jsx';
import CircleRing from './CircleRing.jsx';
import { BellIcon, ChatIcon, InviteIcon, LinkIcon, LogOutIcon, PhoneIcon, PlusIcon, SearchIcon } from './Icons.jsx';

// The blue column on the left (concept A): who you are, your circles, and the quick actions.
export default function Sidebar({
  session,
  circles,
  error,
  onRetry,
  selectedId,
  summaries = {},
  onCreate,
  onJoin,
  onInvite,
  onLogOut,
  unread = 0,
  onNotifications,
}) {
  const [query, setQuery] = useState('');
  const [filter, setFilter] = useState('all'); // 'all' | 'unread'
  const items = circles?.items ?? [];
  const sorted = sortCirclesByLatestMessage(items, summaries);
  const unreadGroupCount = countUnreadGroups(items, summaries);
  const myId = lower(session?.userId);

  const byFilter = filter === 'unread'
    ? sorted.filter((c) => (summaries[lower(c.groupId)]?.unreadCount ?? 0) > 0)
    : sorted;
  const shown = query.trim()
    ? byFilter.filter((c) => lower(c.groupName).includes(lower(query.trim())))
    : byFilter;

  // With no circle open, Chats goes to the first unread group or the first one in the list
  const firstUnread = sorted.find((c) => (summaries[lower(c.groupId)]?.unreadCount ?? 0) > 0);
  const chatId = selectedId ?? firstUnread?.groupId ?? sorted[0]?.groupId;
  const total = circles?.totalItems ?? items.length;

  return (
    <aside className="side" aria-label="Your circles">
      <div className="side__me">
        <Avatar name={session.name} size="large" you />
        <div className="side__me-text">
          <span className="side__me-name">{session.name}</span>
          <span className="side__me-meta">
            {circles ? `${total} ${total === 1 ? 'circle' : 'circles'}` : '\u00a0'}
          </span>
        </div>
        <button
          type="button"
          className="side__round side__bell"
          aria-label={unread > 0 ? `Notifications, ${unread} new` : 'Notifications'}
          title="Notifications"
          onClick={onNotifications}
        >
          <BellIcon />
          {unread > 0 && (
            <span className="side__badge" aria-hidden="true">{unread > 9 ? '9+' : unread}</span>
          )}
        </button>
        <button type="button" className="side__round" aria-label="Log out" title="Log out" onClick={onLogOut}>
          <LogOutIcon />
        </button>
      </div>

      <div className="side__heading-row">
        <h2 className="side__heading">Your circles</h2>
        <div className="side__heading-actions">
          <button type="button" className="side__round" aria-label="Create a circle" title="Create a circle" onClick={onCreate}>
            <PlusIcon />
          </button>
          <button type="button" className="side__round" aria-label="Join with a code" title="Join with a code" onClick={onJoin}>
            <LinkIcon />
          </button>
        </div>
      </div>

      {items.length > 0 && (
        <>
          <div className="side__search">
            <label className="sr-only" htmlFor="circle-search">Search your circles</label>
            <SearchIcon className="side__search-icon" />
            <input
              id="circle-search"
              type="search"
              className="side__search-input"
              placeholder="Search your circles"
              value={query}
              onChange={(e) => setQuery(e.target.value)}
            />
          </div>
          <div className="side__filters" role="tablist" aria-label="Filter circles">
            <button
              type="button"
              role="tab"
              aria-selected={filter === 'all'}
              className={`side__chip${filter === 'all' ? ' is-active' : ''}`}
              onClick={() => setFilter('all')}
            >
              All
            </button>
            <button
              type="button"
              role="tab"
              aria-selected={filter === 'unread'}
              className={`side__chip${filter === 'unread' ? ' is-active' : ''}`}
              onClick={() => setFilter('unread')}
            >
              Unread ({unreadGroupCount})
            </button>
          </div>
        </>
      )}

      <nav className="side__list" aria-label="Circles">
        {error ? (
          <div className="side__note" role="alert">
            <p>{error}</p>
            <button type="button" className="side__note-button" onClick={onRetry}>Try again</button>
          </div>
        ) : !circles ? (
          <p className="side__note" role="status">Loading your circles…</p>
        ) : items.length === 0 ? (
          <p className="side__note">No circles yet. Create one, or join with a code someone sent you.</p>
        ) : filter === 'unread' && unreadGroupCount === 0 ? (
          <p className="side__note" role="status">All caught up — no unread chats.</p>
        ) : shown.length === 0 ? (
          <p className="side__note" role="status">No circle is called “{query.trim()}”.</p>
        ) : (
          shown.map((circle) => {
            const summary = summaries[lower(circle.groupId)];
            const groupUnread = summary?.unreadCount ?? 0;
            const preview = summary?.lastMessage
              ? latestPreviewText(summary.lastMessage, myId)
              : (circle.groupDescription || memberCount(circle.memberCount));
            const timeLabel = summary?.lastMessage?.createdAt
              ? formatSidebarTime(summary.lastMessage.createdAt)
              : '';
            const active = lower(circle.groupId) === lower(selectedId);
            return (
              <NavLink
                key={circle.groupId}
                to={`/groups/${circle.groupId}`}
                className={() => `side__circle${active ? ' is-active' : ''}${groupUnread > 0 ? ' has-unread' : ''}`}
                aria-current={active ? 'page' : undefined}
              >
                <CircleRing count={circle.memberCount} />
                <span className="side__circle-text">
                  <span className="side__circle-top">
                    <span className="side__circle-name">{circle.groupName}</span>
                    {timeLabel ? (
                      <span className={`side__circle-time${groupUnread > 0 ? ' is-unread' : ''}`}>{timeLabel}</span>
                    ) : (
                      circle.myRole !== 'MEMBER' && <span className="side__circle-role">{ROLE_LABELS[circle.myRole]}</span>
                    )}
                  </span>
                  <span className="side__circle-bottom">
                    <span className="side__circle-meta">{preview}</span>
                    {groupUnread > 0 && (
                      <span
                        className="side__unread-badge"
                        aria-label={`${groupUnread} unread ${groupUnread === 1 ? 'message' : 'messages'}`}
                      >
                        {groupUnread > 99 ? '99+' : groupUnread}
                      </span>
                    )}
                  </span>
                </span>
              </NavLink>
            );
          })
        )}
      </nav>

      {/* Bottom-left quick actions: Chats, Call history, and Invite. */}
      <div className="side__actions">
        <Link className="side__action" to={chatId ? `/groups/${chatId}` : '/dashboard'} state={{ showChat: true }}>
          <span className="side__action-icon">
            <ChatIcon />
            {unreadGroupCount > 0 && (
              <span
                className="side__unread-badge side__unread-badge--action"
                aria-label={`${unreadGroupCount} unread ${unreadGroupCount === 1 ? 'chat' : 'chats'}`}
              >
                {unreadGroupCount > 99 ? '99+' : unreadGroupCount}
              </span>
            )}
          </span>
          Chats
        </Link>
        <NavLink
          className={({ isActive }) => `side__action${isActive ? ' is-active' : ''}`}
          to="/calls"
        >
          <PhoneIcon />
          Call history
        </NavLink>
        <button type="button" className="side__action" disabled={!selectedId} onClick={onInvite}>
          <InviteIcon />
          Invite
        </button>
      </div>
    </aside>
  );
}
