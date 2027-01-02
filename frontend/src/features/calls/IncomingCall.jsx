import { useCallback, useEffect, useRef, useState } from 'react';
import { Outlet, useNavigate } from 'react-router';
import { readSession } from '../../auth.js';
import { getCircle } from '../groups/api.js';
import Dialog from '../groups/components/Dialog.jsx';
import { lower } from '../groups/format.js';
import { getPreferences } from '../notifications/api.js';
import { connectLive } from '../notifications/live.js';
import { startRinging } from './ringtone.js';
import '../groups/groups.css';

const RING_FOR_MS = 30_000;

// A circle's own call and an event's call can be going on in the same circle
const idOf = (call) => lower(call.callId ?? call.groupId);

// Wraps the circle and expense pages, so a call rings on any of them. call-service sends CALL_STARTED to
// everyone else in the circle, CALL_ENDED when the last person leaves, and CALL_JOINED when you pick up
// in another tab.
export default function IncomingCall() {
  const navigate = useNavigate();
  const [call, setCall] = useState(null); // { callId, eventId, groupId, callerName, circleName }
  const pendingRef = useRef(null);
  const stop = useCallback(() => {
    pendingRef.current = null;
    setCall(null);
  }, []);

  useEffect(() => {
    return connectLive({
      onStatus: () => {},
      onUpdate: ({ type, payload }) => {
        if (type === 'CALL_STARTED') {
          const callGroupId = lower(payload.groupId);
          pendingRef.current = idOf(payload);
          const token = readSession()?.token;
          const prefsCheck = token ? getPreferences(token).catch(() => null) : Promise.resolve(null);
          prefsCheck.then((prefs) => {
            if (pendingRef.current !== idOf(payload)) return;
            if (prefs?.disabledTypes?.includes('CALL')) return;
            if (prefs?.mutedGroupIds?.includes(callGroupId)) return;
            setCall(payload);
            if (token) {
              getCircle(token, payload.groupId)
                .then((circle) => setCall((c) => (c === payload ? { ...c, circleName: circle.groupName } : c)))
                .catch(() => {}); // rings without the circle's name
            }
          });
        } else if (type === 'CALL_ENDED' || type === 'CALL_JOINED') {
          const over = idOf(payload);
          if (pendingRef.current === over) pendingRef.current = null;
          setCall((c) => (c && idOf(c) === over ? null : c));
        }
      },
    });
  }, []);

  const ringingId = call ? idOf(call) : null;
  useEffect(() => {
    if (!ringingId) return undefined;
    const silence = startRinging();
    const timer = setTimeout(stop, RING_FOR_MS);
    return () => {
      silence();
      clearTimeout(timer);
    };
  }, [ringingId, stop]);

  return (
    <>
      <Outlet />
      <Dialog
        open={Boolean(call)}
        onClose={stop}
        title={`${call?.callerName} is calling`}
        description={call?.circleName ? `Call in ${call.circleName}` : 'Call in one of your circles'}
      >
        <div className="dialog__actions">
          <button type="button" className="pill-button pill-button--outline" onClick={stop}>Decline</button>
          <button
            type="button"
            className="pill-button"
            onClick={() => {
              stop();
              navigate(call.eventId ? `/calls/${call.callId}` : `/groups/${call.groupId}/call`);
            }}
          >
            Pick up
          </button>
        </div>
      </Dialog>
    </>
  );
}
