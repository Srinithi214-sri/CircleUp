// Pure helpers for tracking active event calls across REST fetches and live WebSocket updates.

const norm = (id) => String(id ?? '').toLowerCase();

/** Indexes an array of ActiveCallResponse records by lowercased eventId. */
export function indexActiveCallsByEvent(calls = []) {
  const map = {};
  if (!Array.isArray(calls)) return map;
  for (const call of calls) {
    if (!call?.eventId || !call?.callId) continue;
    if (call.status && call.status !== 'ACTIVE') continue;
    map[norm(call.eventId)] = call;
  }
  return map;
}

/**
 * Applies a live CALL_STARTED or CALL_ENDED event from /topic/groups/{groupId}.
 * Returns a new map only when something changes.
 */
export function applyLiveCallEvent(current = {}, message) {
  if (!message?.type) return current;
  const payload = message.payload || {};
  const eventKey = payload.eventId ? norm(payload.eventId) : null;
  const callId = payload.callId ? norm(payload.callId) : null;

  if (message.type === 'CALL_STARTED') {
    if (!eventKey || !payload.callId) return current;
    return {
      ...current,
      [eventKey]: {
        ...(current[eventKey] || {}),
        callId: payload.callId,
        eventId: payload.eventId,
        groupId: payload.groupId,
        eventTitle: payload.eventTitle,
        hostUserId: payload.hostUserId,
        hostName: payload.callerName,
        status: 'ACTIVE',
        startedAt: payload.startedAt ?? current[eventKey]?.startedAt ?? new Date().toISOString(),
      },
    };
  }

  if (message.type === 'CALL_ENDED') {
    let changed = false;
    const next = { ...current };
    if (eventKey && next[eventKey]) {
      delete next[eventKey];
      changed = true;
    } else if (callId) {
      for (const [k, v] of Object.entries(next)) {
        if (norm(v?.callId) === callId) {
          delete next[k];
          changed = true;
        }
      }
    }
    return changed ? next : current;
  }

  return current;
}

/**
 * Computes the UTC epoch ms when the event creator's "Start call" button unlocks.
 * - Returns null while reminderOffsetsMinutes hasn't loaded yet (keeps button hidden safely).
 * - Uses the final/nearest reminder offset (start - min(offsets) minutes) so default [60, 1440]
 *   unlocks 1 hour before the event instead of 24 hours early.
 * - Falls back to startDateTime when reminderOffsetsMinutes is explicitly empty ([]).
 */
export function computeCallAvailableAt(startDateTime, reminderOffsetsMinutes) {
  const startMs = Date.parse(startDateTime);
  if (!Number.isFinite(startMs)) return null;
  if (!Array.isArray(reminderOffsetsMinutes)) return null;
  const offsets = reminderOffsetsMinutes.map(Number).filter((n) => Number.isFinite(n) && n > 0);
  if (offsets.length === 0) return startMs;
  const triggerOffset = Math.min(...offsets);
  return startMs - triggerOffset * 60_000;
}

/** True once the event's reminder time has been reached (live event or wall clock). */
export function isCallStartUnlocked({
  startDateTime,
  reminderOffsetsMinutes,
  reminderReached = false,
  nowMs = Date.now(),
}) {
  if (reminderReached) return true;
  const opensAt = computeCallAvailableAt(startDateTime, reminderOffsetsMinutes);
  if (opensAt == null) return false;
  return nowMs >= opensAt;
}

/**
 * Decides which call button (if any) to display on an event poll card.
 * - YES users (and the event creator) see "Join" whenever a call is active.
 * - Only the event creator sees "Start call" when no call is active AND the reminder time has been reached.
 * - Before reminder time, the creator sees a quiet "locked" indicator with the unlock timestamp.
 * - NO / MAYBE / unvoted non-creators see nothing.
 */
export function resolveEventCallAction({
  eventId,
  myVote,
  isCreator,
  activeCall,
  isCancelled,
  isCompleted,
  startDateTime,
  reminderOffsetsMinutes,
  reminderReached = false,
  nowMs = Date.now(),
}) {
  if (!eventId || isCancelled || isCompleted) return null;
  const canJoin = Boolean(isCreator || String(myVote ?? '').toUpperCase() === 'YES');
  if (activeCall?.callId && activeCall.status !== 'ENDED') {
    return canJoin ? { mode: 'join', callId: activeCall.callId, label: 'Join' } : null;
  }
  if (!isCreator) return null;
  if (isCallStartUnlocked({ startDateTime, reminderOffsetsMinutes, reminderReached, nowMs })) {
    return { mode: 'start', eventId, label: 'Start call' };
  }
  const opensAt = computeCallAvailableAt(startDateTime, reminderOffsetsMinutes);
  return opensAt != null ? { mode: 'locked', opensAt } : null;
}
