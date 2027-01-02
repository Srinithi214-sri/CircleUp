import { useCallback, useRef, useState } from 'react';
import { Link, useNavigate, useParams } from 'react-router';
import { LiveKitRoom, VideoConference } from '@livekit/components-react';
import { ConnectionError, ConnectionErrorReason } from 'livekit-client';
import '@livekit/components-styles';
import { request } from '../../api.js';
import { readSession } from '../../auth.js';
import { lower } from '../groups/format.js';
import { useLoad } from '../groups/hooks.js';
import { endCallById, joinCallById, leaveCallById } from './api.js';
import '../groups/groups.css';

// /groups/:groupId/call starts or joins the circle's own call. /calls/:callId joins any call that is going on.
export default function CallPage() {
  const { groupId, callId } = useParams();
  const navigate = useNavigate();
  const session = readSession();
  const byId = Boolean(callId);
  const endingRef = useRef(false);
  const [connectError, setConnectError] = useState(null);
  const [ending, setEnding] = useState(false);

  const join = useCallback(async () => {
    if (byId) {
      return joinCallById(callId);
    }
    return JSON.parse(await request(`/calls/${encodeURIComponent(groupId)}/join`, {
      method: 'POST',
      token: session?.token,
    }));
  }, [byId, callId, groupId, session?.token]);

  const { data: call, error: joinError } = useLoad(join);
  const error = joinError ?? connectError;
  const backTarget = call?.groupId ? `/groups/${call.groupId}` : groupId ? `/groups/${groupId}` : '/dashboard';
  // Only an event's call has a host who can end it for everyone
  const isHost = Boolean(call?.eventId && call?.hostUserId && session?.userId
    && lower(call.hostUserId) === lower(session.userId));

  function handleError(err) {
    if (!(err instanceof ConnectionError) || err.reason === ConnectionErrorReason.Cancelled) return;
    console.error(err);
    setConnectError(new Error("Couldn't connect to the call. Check your internet connection, then try again."));
  }

  async function handleDisconnected() {
    if (call?.callId && !endingRef.current) {
      await leaveCallById(call.callId).catch(() => {});
    }
    navigate(backTarget, { replace: true });
  }

  async function handleEndForAll() {
    if (!isHost || ending) return;
    endingRef.current = true;
    setEnding(true);
    try {
      await endCallById(callId);
    } catch {
      // Fall through and leave room view
    } finally {
      navigate(backTarget, { replace: true });
    }
  }

  if (!call || error) {
    return (
      <main className="join">
        <div className="join__card" role={error ? 'alert' : 'status'}>
          <p>{error ? error.message : 'Joining the call…'}</p>
          {error && <Link className="button button--small" to={backTarget}>Back to the circle</Link>}
        </div>
      </main>
    );
  }

  return (
    <div style={{ position: 'relative', height: '100dvh' }}>
      {isHost && (
        <button
          type="button"
          className="pill-button"
          disabled={ending}
          onClick={handleEndForAll}
          style={{
            position: 'fixed',
            top: '14px',
            right: '14px',
            zIndex: 50,
            background: '#b3261e',
            color: '#fff',
            border: 0,
          }}
        >
          {ending ? 'Ending…' : 'End call for all'}
        </button>
      )}
      <LiveKitRoom
        serverUrl={call.url}
        token={call.token}
        connect
        audio
        video={false}
        data-lk-theme="default"
        style={{ height: '100dvh' }}
        onDisconnected={handleDisconnected}
        onError={handleError}
      >
        <VideoConference />
      </LiveKitRoom>
    </div>
  );
}
