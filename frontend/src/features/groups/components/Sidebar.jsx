import { useState } from 'react';
import { Link, NavLink } from 'react-router';
import { lower, memberCount, ROLE_LABELS } from '../format.js';
import Avatar from './Avatar.jsx';
import CircleRing from './CircleRing.jsx';
import { BellIcon, CalendarIcon, InviteIcon, LinkIcon, LogOutIcon, PlusIcon, ReceiptIcon, SearchIcon } from './Icons.jsx';

// The blue column on the left (concept A): who you are, your circles, and the quick actions.
export default function Sidebar({
  session, circles, error, onRetry, selectedId, onCreate, onJoin, onInvite, onLogOut, unread = 0, onNotifications,
}) {
  const [query, setQuery] = useState('');
  const items = circles?.items ?? [];
  const shown = query.trim()
    ? items.filter((c) => lower(c.groupName).includes(lower(query.trim())))
    : items;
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
        ) : shown.length === 0 ? (
          <p className="side__note" role="status">No circle is called “{query.trim()}”.</p>
        ) : (
          shown.map((circle) => (
            <NavLink
              key={circle.groupId}
              to={`/groups/${circle.groupId}`}
              className={() => `side__circle${lower(circle.groupId) === lower(selectedId) ? ' is-active' : ''}`}
              aria-current={lower(circle.groupId) === lower(selectedId) ? 'page' : undefined}
            >
              <CircleRing count={circle.memberCount} />
              <span className="side__circle-text">
                <span className="side__circle-name">{circle.groupName}</span>
                <span className="side__circle-meta">{circle.groupDescription || memberCount(circle.memberCount)}</span>
              </span>
              {circle.myRole !== 'MEMBER' && <span className="side__circle-role">{ROLE_LABELS[circle.myRole]}</span>}
            </NavLink>
          ))
        )}
      </nav>

      {/* The design's three quick actions. They act on the circle that's open. */}
      <div className="side__actions">
        <button type="button" className="side__action" disabled aria-describedby="side-soon">
          <CalendarIcon />
          Plan event
          <span className="soon-tag">Soon</span>
        </button>
        {selectedId ? (
          <Link className="side__action" to={`/groups/${selectedId}/expenses/new`}>
            <ReceiptIcon />
            Add expense
          </Link>
        ) : (
          <button type="button" className="side__action" disabled>
            <ReceiptIcon />
            Add expense
          </button>
        )}
        <button type="button" className="side__action" disabled={!selectedId} onClick={onInvite}>
          <InviteIcon />
          Invite
        </button>
        <span id="side-soon" className="sr-only">Events are coming soon.</span>
      </div>
    </aside>
  );
}
