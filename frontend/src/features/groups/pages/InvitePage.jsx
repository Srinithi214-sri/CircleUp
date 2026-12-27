import { useEffect, useRef, useState } from 'react';
import { Link, useNavigate, useParams } from 'react-router';
import { logout } from '../../../api.js';
import { readSession, rememberDestination } from '../../../auth.js';
import Wordmark from '../../../components/Wordmark.jsx';
import { acceptInvite } from '../api.js';
import { describeInviteError } from '../errors.js';
import { useAuthRedirect } from '../hooks.js';
import '../groups.css';

// /invite/:token, the personal link sent by email or from someone's phone. Accepts as soon as it opens,
// then shows the circle. Someone who isn't logged in logs in (or registers) first and comes back here (see App.jsx).
export default function InvitePage() {
  const { token } = useParams();
  const navigate = useNavigate();
  const onAuthError = useAuthRedirect();
  const [error, setError] = useState(null);
  const [session] = useState(readSession);
  // React runs effects twice in development (StrictMode); the second call would find the link used
  const started = useRef(false);

  useEffect(() => {
    if (started.current) return;
    started.current = true;
    acceptInvite(session.token, token)
      .then((circle) => navigate(`/groups/${circle.groupId}`, { replace: true }))
      .catch((err) => {
        if (!onAuthError(err)) setError(err);
      });
  }, [session.token, token, navigate, onAuthError]);

  // An email invite only works for the account with that address: log out, and come back here after logging in
  function switchAccount() {
    logout();
    rememberDestination(`/invite/${encodeURIComponent(token)}`);
    navigate('/login', { replace: true });
  }

  const wrongAccount = error?.data?.reason === 'WRONG_ACCOUNT';

  return (
    <main className="join">
      <Wordmark />
      {error ? (
        <div className="join__card" role="alert">
          <h1 className="join__title">Couldn’t join</h1>
          <p>{describeInviteError(error)}</p>
          {wrongAccount && <p className="join__note">You’re logged in as {session.email}.</p>}
          <div className="join__actions">
            {wrongAccount && (
              <button type="button" className="button button--small" onClick={switchAccount}>
                Log in with another account
              </button>
            )}
            <Link className={wrongAccount ? 'text-button' : 'button button--small'} to="/dashboard">
              Go to your circles
            </Link>
          </div>
        </div>
      ) : (
        <p className="join__card" role="status">Joining the circle…</p>
      )}
    </main>
  );
}
