// Pure helpers for Call History grouping, search filtering, and formatting.

const norm = (id) => String(id ?? '').toLowerCase();

/**
 * Splits active calls + paginated history into deduplicated { ongoing, recent } lists.
 * Active calls returned by GET /api/calls/active are always placed in Ongoing first
 * (even if the user only switched RSVP to YES after the call started).
 */
export function partitionCalls(historyItems = [], activeCalls = []) {
  const activeById = new Map();
  for (const call of Array.isArray(activeCalls) ? activeCalls : []) {
    if (call?.callId && (!call.status || call.status === 'ACTIVE')) {
      activeById.set(norm(call.callId), call);
    }
  }

  const seen = new Set();
  const ongoing = [];
  const recent = [];

  for (const item of Array.isArray(historyItems) ? historyItems : []) {
    if (!item?.callId) continue;
    const key = norm(item.callId);
    if (seen.has(key)) continue;
    seen.add(key);

    if (item.status === 'ACTIVE' || activeById.has(key)) {
      const live = activeById.get(key);
      ongoing.push({
        ...item,
        status: 'ACTIVE',
        canJoin: true,
        joinedCount: live?.joinedCount ?? item.joinedCount ?? 0,
      });
    } else {
      recent.push(item);
    }
  }

  // Add any active calls the user is allowed to join that aren't in their history rows yet.
  for (const [key, call] of activeById.entries()) {
    if (seen.has(key)) continue;
    ongoing.push({
      callId: call.callId,
      eventId: call.eventId,
      groupId: call.groupId,
      eventTitle: call.eventTitle,
      hostUserId: call.hostUserId,
      hostName: call.hostName,
      status: 'ACTIVE',
      direction: call.isHost ? 'OUTGOING' : 'INCOMING',
      myStatus: call.alreadyJoined ? 'JOINED' : 'INVITED',
      endedReason: null,
      startedAt: call.startedAt,
      endedAt: null,
      durationSeconds: null,
      joinedCount: call.joinedCount ?? 0,
      invitedCount: 0,
      canJoin: true,
      participants: [],
    });
  }

  const byStartDesc = (a, b) => Date.parse(b.startedAt || 0) - Date.parse(a.startedAt || 0);
  ongoing.sort(byStartDesc);
  recent.sort(byStartDesc);
  return { ongoing, recent };
}

/** Case-insensitive search across event title, group name, and host name. */
export function filterCalls(calls = [], query = '', groupNames = new Map()) {
  const q = String(query ?? '').trim().toLowerCase();
  if (!q) return calls;
  return calls.filter((call) => {
    const title = String(call.eventTitle ?? '').toLowerCase();
    const groupName = String(groupNames.get(norm(call.groupId)) ?? '').toLowerCase();
    const hostName = String(call.hostName ?? '').toLowerCase();
    return title.includes(q) || groupName.includes(q) || hostName.includes(q);
  });
}

/** Formats call duration in seconds as e.g. "45s", "4m 12s", or "1h 05m". */
export function formatDuration(seconds) {
  if (seconds == null || Number.isNaN(Number(seconds))) return '';
  const total = Math.max(0, Math.floor(Number(seconds)));
  if (total < 60) return `${total}s`;
  const h = Math.floor(total / 3600);
  const m = Math.floor((total % 3600) / 60);
  const s = total % 60;
  if (h > 0) return `${h}h ${String(m).padStart(2, '0')}m`;
  return s > 0 ? `${m}m ${s}s` : `${m}m`;
}

const timeFmt = new Intl.DateTimeFormat('en-IN', { hour: '2-digit', minute: '2-digit' });
const dateFmt = new Intl.DateTimeFormat('en-IN', { day: 'numeric', month: 'short' });
const fullFmt = new Intl.DateTimeFormat('en-IN', {
  day: 'numeric',
  month: 'long',
  year: 'numeric',
  hour: '2-digit',
  minute: '2-digit',
});

/** Compact time label for call rows (today -> time, older -> short date). */
export function formatCallTime(iso, now = new Date()) {
  const ms = Date.parse(iso);
  if (!ms) return '';
  const d = new Date(ms);
  const sameDay = d.getFullYear() === now.getFullYear()
    && d.getMonth() === now.getMonth()
    && d.getDate() === now.getDate();
  return sameDay ? timeFmt.format(d) : dateFmt.format(d);
}

/** Full localized timestamp for the call details pane. */
export function formatCallFullTime(iso) {
  const ms = Date.parse(iso);
  return ms ? fullFmt.format(ms) : '';
}

export function formatEndedReason(reason) {
  if (reason === 'HOST_ENDED') return 'Ended by host';
  if (reason === 'ALL_LEFT') return 'Everyone left';
  return reason || '';
}
