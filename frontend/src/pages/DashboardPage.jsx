import { useCallback, useEffect, useState } from 'react';
import { useNavigate } from 'react-router';
import { getMyGroups } from '../api.js';
import { clearToken, readSession } from '../auth.js';
import Wordmark from '../components/Wordmark.jsx';

function initials(name = '') {
  const parts = name.trim().split(/\s+/).filter(Boolean);
  return (parts[0]?.[0] ?? '?').toUpperCase() + (parts[1]?.[0] ?? '').toUpperCase();
}

const ROLE_LABELS = { OWNER: 'Owner', ADMIN: 'Admin', MEMBER: 'Member' };

export default function DashboardPage() {
  const navigate = useNavigate();
  const [session] = useState(readSession);
  const [groups, setGroups] = useState(null); // null while loading
  const [error, setError] = useState('');

  const logOut = useCallback(() => {
    clearToken();
    navigate('/login', { replace: true });
  }, [navigate]);

  const load = useCallback(async () => {
    setError('');
    setGroups(null);
    try {
      const page = await getMyGroups(session.token);
      setGroups(page.items ?? []);
    } catch (err) {
      if (err.status === 401) {
        logOut(); // token expired or no longer accepted
        return;
      }
      setError(err.message);
      setGroups([]);
    }
  }, [session.token, logOut]);

  useEffect(() => {
    load();
  }, [load]);

  const firstName = session.name.split(/\s+/)[0];

  return (
    <div className="dash">
      <header className="dash__bar">
        <Wordmark className="wordmark--light" />
        <div className="dash__account">
          <span className="dash__avatar" aria-hidden="true">{initials(session.name)}</span>
          <span className="dash__name">{session.name}</span>
          <button type="button" className="button button--ghost" onClick={logOut}>
            Log out
          </button>
        </div>
      </header>

      <main className="dash__main">
        <h1 className="dash__title">Hi, {firstName}.</h1>

        <section className="dash__section" aria-labelledby="groups-heading">
          <h2 id="groups-heading" className="dash__heading">Your groups</h2>

          {error ? (
            <div className="dash__state" role="alert">
              <p>{error}</p>
              <button type="button" className="button button--small" onClick={load}>
                Try again
              </button>
            </div>
          ) : groups === null ? (
            <p className="dash__state" role="status">Loading your groups…</p>
          ) : groups.length === 0 ? (
            <div className="dash__state dash__state--empty">
              <p className="dash__empty-title">You're not in a group yet.</p>
              <p>Groups you create or join will show up here.</p>
            </div>
          ) : (
            <ul className="group-list">
              {groups.map((group) => (
                <li key={group.groupId} className="group-card">
                  <span className="group-card__badge" aria-hidden="true">{initials(group.groupName)}</span>
                  <div className="group-card__body">
                    <p className="group-card__name">{group.groupName}</p>
                    {group.groupDescription && <p className="group-card__desc">{group.groupDescription}</p>}
                  </div>
                  <p className="group-card__meta">
                    {group.memberCount} {group.memberCount === 1 ? 'member' : 'members'}
                    {group.myRole && <span className="group-card__role">{ROLE_LABELS[group.myRole] ?? group.myRole}</span>}
                  </p>
                </li>
              ))}
            </ul>
          )}
        </section>
      </main>
    </div>
  );
}
