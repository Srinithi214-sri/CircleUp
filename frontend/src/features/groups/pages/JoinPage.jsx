import { useEffect, useRef, useState } from 'react';
import { Link, useNavigate, useParams } from 'react-router';
import { readSession } from '../../../auth.js';
import Wordmark from '../../../components/Wordmark.jsx';
import { joinCircle } from '../api.js';
import { describeJoinError } from '../errors.js';
import { useAuthRedirect } from '../hooks.js';
import '../groups.css';

// /join/:code, the link "Copy link" puts on the clipboard. Joins as soon as it opens, then shows the circle.
// Someone who isn't logged in is sent to log in first and comes back here afterwards (see App.jsx).
export default function JoinPage() {
  const { code } = useParams();
  const navigate = useNavigate();
  const onAuthError = useAuthRedirect();
  const [error, setError] = useState(null);
  // React runs effects twice in development (StrictMode); joining twice would fail with "already in it"
  const started = useRef(false);

  useEffect(() => {
    if (started.current) return;
    started.current = true;
    joinCircle(readSession().token, code)
      .then((circle) => navigate(`/groups/${circle.groupId}`, { replace: true }))
      .catch((err) => {
        if (!onAuthError(err)) setError(err);
      });
  }, [code, navigate, onAuthError]);

  return (
    <main className="join">
      <Wordmark />
      {error ? (
        <div className="join__card" role="alert">
          <h1 className="join__title">Couldn’t join</h1>
          <p>{describeJoinError(error)}</p>
          <Link className="button button--small" to="/dashboard">Go to your circles</Link>
        </div>
      ) : (
        <p className="join__card" role="status">Joining the circle…</p>
      )}
    </main>
  );
}
