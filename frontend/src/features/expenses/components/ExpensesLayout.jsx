import { useCallback, useMemo, useState } from 'react';
import { Link, NavLink, Outlet, useLocation, useParams, useSearchParams } from 'react-router';
import { readSession } from '../../../auth.js';
import Wordmark from '../../../components/Wordmark.jsx';
import { getGroup } from '../api.js';
import { describeError, GROUP_GONE } from '../errors.js';
import { useLoad } from '../hooks.js';
import { ChevronLeftIcon } from './Icons.jsx';
import { LoadError, Loading } from './States.jsx';

const lower = (value) => String(value ?? '').toLowerCase();

// The frame around every expense screen: the app bar, the group's name and the tabs. It loads the
// group once (name, owner, members) and hands it to the screen below through the outlet context.
export default function ExpensesLayout() {
  const { groupId } = useParams();
  const { pathname } = useLocation();
  const [searchParams] = useSearchParams();
  const [session] = useState(readSession);
  const base = `/groups/${groupId}/expenses`;
  const backTo = `/groups/${groupId}`;

  const loadGroup = useCallback(() => getGroup(session.token, groupId), [session.token, groupId]);
  const { data: group, error, reload } = useLoad(loadGroup);

  const context = useMemo(() => {
    if (!group) return null;
    const myId = lower(session.userId);
    const names = new Map(group.members.map((m) => [lower(m.userId), m.name || 'A member']));
    return {
      session,
      groupId: lower(group.groupId),
      group,
      base,
      myId,
      isOwner: lower(group.groupOwnerId) === myId,
      members: group.members.map((m) => ({ userId: lower(m.userId), name: m.name || 'A member' })),
      // Everyone is called by name; the current user is "You". Someone who has left the group
      // still appears in old expenses, but group-service no longer knows their name.
      nameFor: (userId) => (lower(userId) === myId ? 'You' : (names.get(lower(userId)) ?? 'Former member')),
      // The person's own name, also for the current user (for messages other people read, like chat)
      fullNameFor: (userId) =>
        names.get(lower(userId)) ?? (lower(userId) === myId && session.name ? session.name : 'Former member'),
    };
  }, [group, session, base]);

  // "Expenses" stays selected on the add, details, edit and full-history screens
  const otherTab = ['/balances', '/owes', '/settle', '/payments'].some((tab) => pathname.endsWith(tab));
  const tabClass = ({ isActive }) => `exp-tab${isActive ? ' is-active' : ''}`;

  return (
    <div className="exp">
      <header className="dash__bar">
        <Wordmark className="wordmark--light" />
        <Link className="button button--ghost exp-back" to={backTo}>
          <ChevronLeftIcon />
          {searchParams.get('from') === 'chat' ? 'Back to chat' : 'Back to circle'}
        </Link>
      </header>

      <main className="exp__main">
        {error ? (
          <LoadError message={describeError(error, { 400: GROUP_GONE, 403: GROUP_GONE, 404: GROUP_GONE })} onRetry={reload} />
        ) : !context ? (
          <Loading>Loading the group…</Loading>
        ) : (
          <>
            <div className="exp__heading">
              <h1 className="exp__title">{group.groupName}</h1>
              <p className="exp__subtitle">
                {group.memberCount} {group.memberCount === 1 ? 'member' : 'members'}
              </p>
            </div>

            <nav className="exp-tabs" aria-label="Group money">
              <NavLink to={base} end className={() => `exp-tab${otherTab ? '' : ' is-active'}`}>
                Expenses
              </NavLink>
              <NavLink to={`${base}/balances`} className={tabClass}>Balances</NavLink>
              <NavLink to={`${base}/owes`} className={tabClass}>Who owes whom</NavLink>
              <NavLink to={`${base}/settle`} className={tabClass}>Settle up</NavLink>
              <NavLink to={`${base}/payments`} className={tabClass}>Payments</NavLink>
            </nav>

            <Outlet context={context} />
          </>
        )}
      </main>
    </div>
  );
}
