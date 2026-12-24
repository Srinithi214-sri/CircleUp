import { Navigate, useOutletContext } from 'react-router';
import CircleRing from '../components/CircleRing.jsx';
import { firstName } from '../format.js';
import { useWideScreen } from '../hooks.js';

// /dashboard: no circle picked yet. On a wide screen the first circle opens by itself, so the page is
// never empty when there's something to show. On a phone the sidebar's list *is* this page.
export default function NoCirclePage() {
  const { session, circles, openCreate, openJoin } = useOutletContext();
  const wide = useWideScreen();
  const first = circles?.items?.[0];

  if (wide && first) return <Navigate to={`/groups/${first.groupId}`} replace />;

  return (
    <main className="circle circle--welcome">
      {circles && circles.items.length === 0 && (
        <div className="welcome">
          <CircleRing count={0} size={96} />
          <h1 className="welcome__title">Welcome, {firstName(session.name)}.</h1>
          <p className="welcome__text">
            A circle is a group of people who plan, spend and settle up together: a trip, a flat, a club.
            Start one, or join a circle someone invited you to.
          </p>
          <div className="welcome__actions">
            <button type="button" className="button button--small" onClick={openCreate}>Create a circle</button>
            <button type="button" className="pill-button pill-button--outline pill-button--large" onClick={openJoin}>
              Join with a code
            </button>
          </div>
        </div>
      )}
    </main>
  );
}
