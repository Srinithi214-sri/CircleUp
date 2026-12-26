import { useCallback, useState } from 'react';
import { Link, useNavigate, useParams } from 'react-router';
import { LiveKitRoom, VideoConference } from '@livekit/components-react';
import { ConnectionError, ConnectionErrorReason } from 'livekit-client';
import '@livekit/components-styles';
import { request } from '../../api.js';
import { readSession } from '../../auth.js';
import { useLoad } from '../groups/hooks.js';
import '../groups/groups.css';

// /groups/:groupId/call: the circle's voice and video call. call-service checks you're a member and
// returns a LiveKit token; the screen itself (tiles, mic, camera, leave) is LiveKit's ready-made one.
export default function CallPage() {
  const { groupId } = useParams();
  const navigate = useNavigate();
  const circle = `/groups/${groupId}`;

  const join = useCallback(
    async () =>
      JSON.parse(await request(`/calls/${encodeURIComponent(groupId)}/join`, { method: 'POST', token: readSession()?.token })),
    [groupId],
  );
  const { data: call, error: joinError } = useLoad(join);
  const [connectError, setConnectError] = useState(null);
  const error = joinError ?? connectError;

  // Cancelled: React mounts screens twice in development, and the first connection is dropped
  function handleError(err) {
    if (!(err instanceof ConnectionError) || err.reason === ConnectionErrorReason.Cancelled) return;
    console.error(err);
    setConnectError(new Error("Couldn't connect to the call. Check your internet connection, then try again."));
  }

  if (!call || error) {
    return (
      <main className="join">
        <div className="join__card" role={error ? 'alert' : 'status'}>
          <p>{error ? error.message : 'Joining the call…'}</p>
          {error && <Link className="button button--small" to={circle}>Back to the circle</Link>}
        </div>
      </main>
    );
  }

  return (
    <LiveKitRoom
      serverUrl={call.url}
      token={call.token}
      connect
      audio
      video
      data-lk-theme="default"
      style={{ height: '100dvh' }}
      onDisconnected={() => navigate(circle, { replace: true })}
      onError={handleError}
    >
      <VideoConference />
    </LiveKitRoom>
  );
}
