import { useState } from 'react';
import { Link } from 'react-router';
import Avatar from '../../groups/components/Avatar.jsx';
import { BellIcon, LinkIcon, LogOutIcon, PlusIcon, SearchIcon } from '../../groups/components/Icons.jsx';
import { lower } from '../../groups/format.js';
import { normalizeId } from '../chatUtils.js';
import GroupListItem from './GroupListItem.jsx';

export default function GroupSidebar({
  session,
  groups,
  loading,
  error,
  onRetry,
  selectedGroupId,
  summariesByGroup,
  unreadByGroup,
  totalUnreadNotifications,
  onSelectGroup,
  onCreateGroup,
  onJoinGroup,
  onOpenNotifications,
  onLogOut,
}) {
  const [query, setQuery] = useState('');
  const list = groups ?? [];
  const trimmed = query.trim();
  const filtered = trimmed
    ? list.filter((g) => lower(g.groupName).includes(lower(trimmed)))
    : list;

  return (
    <aside className="chat-side" aria-label="Group conversations">
      <div className="chat-side__me">
        <Avatar name={session.name} size="large" you />
        <div className="chat-side__me-text">
          <span className="chat-side__me-name">{session.name}</span>
          <span className="chat-side__me-meta">{session.email}</span>
        </div>
        <button
          type="button"
          className="side__round side__bell"
          aria-label={totalUnreadNotifications > 0 ? `Notifications, ${totalUnreadNotifications} new` : 'Notifications'}
          title="Notifications"
          onClick={onOpenNotifications}
        >
          <BellIcon />
          {totalUnreadNotifications > 0 && (
            <span className="side__badge" aria-hidden="true">
              {totalUnreadNotifications > 9 ? '9+' : totalUnreadNotifications}
            </span>
          )}
        </button>
        <button type="button" className="side__round" aria-label="Log out" title="Log out" onClick={onLogOut}>
          <LogOutIcon />
        </button>
      </div>

      <div className="chat-side__heading-row">
        <h2 className="chat-side__heading">Chats</h2>
        <div className="chat-side__heading-actions">
          <button type="button" className="side__round" aria-label="Create a circle" title="Create a circle" onClick={onCreateGroup}>
            <PlusIcon />
          </button>
          <button type="button" className="side__round" aria-label="Join with a code" title="Join with a code" onClick={onJoinGroup}>
            <LinkIcon />
          </button>
        </div>
      </div>

      {list.length > 0 && (
        <div className="side__search">
          <label className="sr-only" htmlFor="chat-group-search">Search chats</label>
          <SearchIcon className="side__search-icon" />
          <input
            id="chat-group-search"
            type="search"
            className="side__search-input"
            placeholder="Search groups"
            value={query}
            onChange={(e) => setQuery(e.target.value)}
          />
        </div>
      )}

      <nav className="chat-side__list" aria-label="Groups">
        {error ? (
          <div className="side__note" role="alert">
            <p>{error}</p>
            <button type="button" className="side__note-button" onClick={onRetry}>Try again</button>
          </div>
        ) : loading ? (
          <p className="side__note" role="status">Loading your groups…</p>
        ) : list.length === 0 ? (
          <p className="side__note">You are not in any circles yet. Create one or join with an invite code to start chatting.</p>
        ) : filtered.length === 0 ? (
          <p className="side__note" role="status">No groups match “{trimmed}”.</p>
        ) : (
          filtered.map((group) => {
            const key = normalizeId(group.groupId);
            return (
              <GroupListItem
                key={group.groupId}
                group={group}
                active={key === normalizeId(selectedGroupId)}
                summary={summariesByGroup[key]}
                unreadCount={unreadByGroup[key] ?? 0}
                myId={session.userId}
                onSelect={onSelectGroup}
              />
            );
          })
        )}
      </nav>

      <div className="chat-side__footer">
        <Link className="side__action" to="/dashboard">
          Circles &amp; Expenses
        </Link>
      </div>
    </aside>
  );
}
