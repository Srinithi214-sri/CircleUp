import { useCallback, useEffect, useRef, useState } from 'react';
import { ApiError } from '../../api.js';
import { CIRCLE_GONE, describeError } from '../groups/errors.js';
import { useAuthRedirect } from '../groups/hooks.js';
import { startSharing, stopSharing, updateLocation } from './api.js';
import { formatTime, getPosition, positionMessage } from './helpers.js';

// Well under the gateway's 100 requests/minute; location-service publishes at most every 5 s anyway
const UPDATE_EVERY_MS = 10_000;
const CLOCK_EVERY_MS = 15_000;
const MIN_MINUTES = 1;
const MAX_MINUTES = 1440;

const DURATIONS = [
  { value: '15', label: '15 minutes' },
  { value: '60', label: '1 hour' },
  { value: '480', label: '8 hours' },
  { value: '1440', label: '24 hours' },
  { value: 'custom', label: 'Custom' },
];

// 404: no session, 409: already stopped, 410: expired
const SESSION_ENDED = new Set([404, 409, 410]);
const ENDED = { kind: 'info', text: 'Your sharing session has ended.' };
const STOPPED = { kind: 'info', text: 'You stopped sharing your location.' };

function formatRemaining(ms) {
  if (ms < 60_000) return 'less than a minute left';
  const minutes = Math.ceil(ms / 60_000);
  if (minutes < 60) return `${minutes} min left`;
  const hours = Math.floor(minutes / 60);
  const rest = minutes % 60;
  return rest ? `${hours} h ${rest} min left` : `${hours} h left`;
}

// myLiveLocation: your entry from useGroupLocations, if any, so sharing from another tab or device shows here too
export default function LocationSharing({ groupId, token, myLiveLocation }) {
  const onAuthError = useAuthRedirect();
  const [duration, setDuration] = useState('60');
  const [customMinutes, setCustomMinutes] = useState('30');
  const [phase, setPhase] = useState('idle'); // idle | starting | sharing | stopping
  const [expiresAt, setExpiresAt] = useState(null);
  const [lastSentAt, setLastSentAt] = useState(null);
  const [notice, setNotice] = useState(null); // { kind: 'error' | 'info', text }
  const [endedExpiresAt, setEndedExpiresAt] = useState(null);
  const [now, setNow] = useState(Date.now);
  const run = useRef(0); // bumped whenever sharing from this page ends, so late answers are ignored
  const hasSession = useRef(false);
  const sessionExpiry = useRef(null);
  const sending = useRef(false);

  // endedExpiry hides that session's marker-based status until its stop event arrives
  const endRun = useCallback((nextNotice, endedExpiry) => {
    run.current += 1;
    hasSession.current = false;
    sessionExpiry.current = null;
    setPhase('idle');
    setExpiresAt(null);
    setLastSentAt(null);
    setNotice(nextNotice);
    if (endedExpiry) setEndedExpiresAt(endedExpiry);
  }, []);

  const sendPosition = useCallback(
    async (myRun, knownPosition) => {
      if (sending.current) return;
      sending.current = true;
      try {
        const position = knownPosition ?? (await getPosition());
        if (myRun !== run.current) return;
        await updateLocation(token, { groupId, ...position });
        if (myRun !== run.current) return;
        setLastSentAt(Date.now());
        setNotice(null);
      } catch (err) {
        if (myRun !== run.current) return;
        if (!(err instanceof ApiError)) {
          if (err?.code === 1) {
            // Permission withdrawn: no further updates are possible
            stopSharing(token, groupId).catch(() => {});
            endRun({ kind: 'error', text: positionMessage(err) }, sessionExpiry.current);
          } else {
            setNotice({ kind: 'error', text: `${positionMessage(err)} Trying again shortly.` });
          }
        } else if (!onAuthError(err)) {
          if (SESSION_ENDED.has(err.status)) endRun(ENDED, sessionExpiry.current);
          else setNotice({ kind: 'error', text: `${describeError(err)} Trying again shortly.` });
        }
      } finally {
        sending.current = false;
      }
    },
    [token, groupId, endRun, onAuthError],
  );

  // Updates, the remaining-time clock and the expiry timer exist only while sharing
  useEffect(() => {
    if (phase !== 'sharing' || !expiresAt) return undefined;
    const myRun = run.current;
    const updates = setInterval(() => sendPosition(myRun), UPDATE_EVERY_MS);
    const clock = setInterval(() => setNow(Date.now()), CLOCK_EVERY_MS);
    const expiry = setTimeout(() => endRun(ENDED, sessionExpiry.current), Math.max(0, Date.parse(expiresAt) - Date.now()));
    return () => {
      clearInterval(updates);
      clearInterval(clock);
      clearTimeout(expiry);
    };
  }, [phase, expiresAt, sendPosition, endRun]);

  // Leaving the page only stops this page's updates; the server session runs until stopped or expired
  useEffect(
    () => () => {
      run.current += 1;
    },
    [token, groupId],
  );

  async function start(event) {
    event.preventDefault();
    if (phase !== 'idle' || hasSession.current) return;
    const minutes = duration === 'custom' ? Number(customMinutes) : Number(duration);
    if (!Number.isInteger(minutes) || minutes < MIN_MINUTES || minutes > MAX_MINUTES) {
      setNotice({ kind: 'error', text: `Choose a duration from ${MIN_MINUTES} to ${MAX_MINUTES} minutes.` });
      return;
    }

    const myRun = ++run.current;
    setPhase('starting');
    setNotice(null);

    // Ask for the position first, so a refused permission never leaves a session behind
    let position;
    try {
      position = await getPosition();
    } catch (err) {
      if (myRun !== run.current) return;
      setPhase('idle');
      setNotice({ kind: 'error', text: positionMessage(err) });
      return;
    }
    if (myRun !== run.current) return;

    try {
      const session = await startSharing(token, { groupId, durationMinutes: minutes });
      if (myRun !== run.current) return;
      hasSession.current = true;
      sessionExpiry.current = session.expiresAt;
      setExpiresAt(session.expiresAt);
      setNow(Date.now());
      setPhase('sharing');
      sendPosition(myRun, position);
    } catch (err) {
      if (myRun !== run.current || onAuthError(err)) return;
      setPhase('idle');
      setNotice({
        kind: 'error',
        text: describeError(err, {
          403: CIRCLE_GONE,
          409: 'You’re already sharing your location in this circle, maybe from another tab or device. Stop that first.',
        }),
      });
    }
  }

  async function stop() {
    if (phase === 'stopping' || phase === 'starting') return;
    const stoppingExpiry = expiresAt ?? myLiveLocation?.expiresAt;
    run.current += 1; // no more updates from here on
    setPhase('stopping');
    try {
      await stopSharing(token, groupId);
      endRun(STOPPED, stoppingExpiry);
    } catch (err) {
      if (onAuthError(err)) return;
      if (err.status === 404) endRun(STOPPED, stoppingExpiry);
      else endRun({ kind: 'error', text: `Couldn’t stop sharing: ${describeError(err)}` });
    }
  }

  const sharingElsewhere =
    phase === 'idle' && myLiveLocation && Date.parse(myLiveLocation.expiresAt) !== Date.parse(endedExpiresAt) ? myLiveLocation : null;
  const shownExpiry = expiresAt ?? sharingElsewhere?.expiresAt;

  return (
    <div className="location-sharing">
      {notice && (
        <p className={`banner banner--${notice.kind} location-sharing__notice`} role={notice.kind === 'error' ? 'alert' : 'status'}>
          {notice.text}
        </p>
      )}

      {phase === 'sharing' || phase === 'stopping' || sharingElsewhere ? (
        <div className="location-sharing__row">
          <p className="location-sharing__status" role="status">
            <strong>{sharingElsewhere ? 'You’re sharing from another tab or device' : 'Sharing your location'}</strong>
            {shownExpiry && (
              <span>
                until {formatTime(shownExpiry)} · {formatRemaining(Date.parse(shownExpiry) - now)}
              </span>
            )}
            {lastSentAt && <span>Last sent {formatTime(lastSentAt)}</span>}
          </p>
          <button type="button" className="button button--small button--danger" onClick={stop} disabled={phase === 'stopping'}>
            {phase === 'stopping' ? 'Stopping…' : 'Stop sharing'}
          </button>
        </div>
      ) : (
        <form className="location-sharing__row" onSubmit={start}>
          <label className="field location-sharing__field">
            <span className="field__label">Share my location for</span>
            <select className="field__input" value={duration} onChange={(e) => setDuration(e.target.value)} disabled={phase !== 'idle'}>
              {DURATIONS.map((d) => (
                <option key={d.value} value={d.value}>{d.label}</option>
              ))}
            </select>
          </label>
          {duration === 'custom' && (
            <label className="field location-sharing__field">
              <span className="field__label">Minutes ({MIN_MINUTES}–{MAX_MINUTES})</span>
              <input
                className="field__input"
                type="number"
                inputMode="numeric"
                min={MIN_MINUTES}
                max={MAX_MINUTES}
                step="1"
                required
                value={customMinutes}
                onChange={(e) => setCustomMinutes(e.target.value)}
                disabled={phase !== 'idle'}
              />
            </label>
          )}
          <button type="submit" className="button button--small" disabled={phase !== 'idle'}>
            {phase === 'starting' ? 'Starting…' : 'Start sharing'}
          </button>
        </form>
      )}

      {(phase === 'sharing' || phase === 'stopping') && (
        <p className="field__hint">Your location updates only while this page is open. If you leave or close the page, others can still see your last shared location until you stop sharing or your session expires.</p>
      )}
    </div>
  );
}
