import { useCallback, useEffect, useMemo, useRef, useState } from 'react';
import { useAuthRedirect } from '../groups/hooks.js';
import { getLiveLocations } from './api.js';

// Event types from location-service's LocationEvents.java
const SHARING_STARTED = 'LOCATION_SHARING_STARTED';
const LOCATION_UPDATED = 'LIVE_LOCATION_UPDATED';
const SHARING_STOPPED = 'LOCATION_SHARING_STOPPED';

const NONE = {};
const time = (value) => Date.parse(value) || 0;
const sameId = (a, b) => String(a).toLowerCase() === String(b).toLowerCase();

function without(locations, userId) {
  const { [userId]: _removed, ...rest } = locations;
  return rest;
}

function removeExpired(locations, now) {
  const expired = Object.values(locations).filter((l) => time(l.expiresAt) <= now);
  return expired.reduce((rest, l) => without(rest, l.userId), locations);
}

// The snapshot has no sessionId, and events may have arrived while it was loading:
// those events (seq > startSeq) win over the snapshot.
function mergeSnapshot(current, snapshot, startSeq, stoppedUsers) {
  const next = {};
  for (const location of snapshot) {
    if (stoppedUsers.get(location.userId) > startSeq) continue;
    const known = current[location.userId];
    if (known && time(known.updatedAt) >= time(location.updatedAt)) {
      next[location.userId] = known;
    } else {
      // Same expiresAt means the same session, so its sessionId still applies
      const sameSession = known && time(known.expiresAt) === time(location.expiresAt);
      next[location.userId] = { ...location, sessionId: sameSession ? known.sessionId : null, seq: 0 };
    }
  }
  for (const [userId, known] of Object.entries(current)) {
    if (!next[userId] && known.seq > startSeq) next[userId] = known;
  }
  return removeExpired(next, Date.now());
}

export function useGroupLocations(groupId, token, subscribeGroup, liveStatus) {
  const onAuthError = useAuthRedirect();
  const [state, setState] = useState({ groupId, byUser: {} });
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState(null);
  const seq = useRef(0);
  const stoppedSessions = useRef(new Set());
  const stoppedUsers = useRef(new Map()); // userId -> seq of their last stop
  const latestRequest = useRef(0);
  const lastStatus = useRef(liveStatus);

  const byUser = state.groupId === groupId ? state.byUser : NONE;

  const update = useCallback(
    (change) =>
      setState((s) => {
        const current = s.groupId === groupId ? s.byUser : {};
        const next = change(current);
        return next === current && s.groupId === groupId ? s : { groupId, byUser: next };
      }),
    [groupId],
  );

  const refresh = useCallback(async () => {
    const request = ++latestRequest.current;
    const startSeq = seq.current;
    setLoading(true);
    try {
      const snapshot = (await getLiveLocations(token, groupId)) ?? [];
      if (request !== latestRequest.current) return;
      update((current) => mergeSnapshot(current, snapshot, startSeq, stoppedUsers.current));
      setError(null);
    } catch (err) {
      if (request === latestRequest.current && !onAuthError(err)) setError(err);
    } finally {
      if (request === latestRequest.current) setLoading(false);
    }
  }, [token, groupId, update, onAuthError]);

  const handleEvent = useCallback(
    ({ type, payload }) => {
      if (!payload?.sessionId || !payload.userId || !sameId(payload.groupId, groupId)) return;
      const { sessionId, userId } = payload;

      if (type === SHARING_STOPPED) {
        stoppedSessions.current.add(sessionId);
        stoppedUsers.current.set(userId, ++seq.current);
        update((current) => {
          const known = current[userId];
          if (!known || (known.sessionId && known.sessionId !== sessionId)) return current;
          return without(current, userId);
        });
        return;
      }
      if (stoppedSessions.current.has(sessionId)) return;

      if (type === SHARING_STARTED) {
        // A marker older than this new session belongs to the previous one
        update((current) => {
          const known = current[userId];
          if (!known || known.sessionId === sessionId || time(known.updatedAt) >= time(payload.startedAt)) return current;
          return without(current, userId);
        });
      } else if (type === LOCATION_UPDATED) {
        if (time(payload.expiresAt) <= Date.now()) return;
        stoppedUsers.current.delete(userId);
        const eventSeq = ++seq.current;
        const { latitude, longitude, updatedAt, expiresAt } = payload;
        update((current) => {
          const known = current[userId];
          if (known && time(known.updatedAt) > time(updatedAt)) return current;
          return {
            ...current,
            [userId]: { userId, groupId: payload.groupId, latitude, longitude, updatedAt, expiresAt, sessionId, seq: eventSeq },
          };
        });
      }
    },
    [groupId, update],
  );

  useEffect(() => {
    if (!groupId) return undefined;
    stoppedSessions.current = new Set();
    stoppedUsers.current = new Map();
    const unsubscribe = subscribeGroup(groupId, handleEvent);
    refresh();
    return unsubscribe;
  }, [groupId, subscribeGroup, handleEvent, refresh]);

  // Events sent while offline are lost, so reload once the connection is back
  useEffect(() => {
    const previous = lastStatus.current;
    lastStatus.current = liveStatus;
    if (liveStatus === 'live' && previous !== 'live') refresh();
  }, [liveStatus, refresh]);

  useEffect(() => {
    const onVisibilityChange = () => {
      if (document.visibilityState === 'visible') refresh();
    };
    document.addEventListener('visibilitychange', onVisibilityChange);
    return () => document.removeEventListener('visibilitychange', onVisibilityChange);
  }, [refresh]);

  // Stops aren't announced on expiry, so drop each location at its expiresAt
  useEffect(() => {
    const expiries = Object.values(byUser).map((l) => time(l.expiresAt));
    if (expiries.length === 0) return undefined;
    const delay = Math.max(0, Math.min(...expiries) - Date.now());
    const timer = setTimeout(() => update((current) => removeExpired(current, Date.now())), delay);
    return () => clearTimeout(timer);
  }, [byUser, update]);

  const locations = useMemo(
    () => Object.values(byUser).map(({ seq: _seq, ...location }) => location),
    [byUser],
  );

  return { locations, loading, error, refresh };
}
