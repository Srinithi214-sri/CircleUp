// Calls to call-service through APISIX (/calls/*, /api/calls/*, /api/events/*/calls).
import { request } from '../../api.js';

const parse = (text) => (text ? JSON.parse(text) : null);

/** GET /api/calls/active: lists active event calls the user is allowed to join (optional groupId filter). */
export async function getActiveCalls(groupId) {
  const query = groupId ? `?groupId=${encodeURIComponent(groupId)}` : '';
  return parse(await request(`/api/calls/active${query}`)) ?? [];
}

/** GET /api/calls/history?page=&size=: paginated call history for the authenticated user. */
export async function getCallHistory({ page = 0, size = 20 } = {}) {
  return parse(await request(`/api/calls/history?page=${encodeURIComponent(page)}&size=${encodeURIComponent(size)}`))
    ?? { items: [], page: 0, size, totalItems: 0, totalPages: 0, hasMore: false };
}

/** POST /api/events/{eventId}/calls: starts the event call (creator only) or returns the active one. */
export async function startEventCall(eventId) {
  return parse(await request(`/api/events/${encodeURIComponent(eventId)}/calls`, {
    method: 'POST',
  }));
}

/** POST /api/calls/{callId}/join: joins an active event call (YES group members only). */
export async function joinCallById(callId) {
  return parse(await request(`/api/calls/${encodeURIComponent(callId)}/join`, {
    method: 'POST',
  }));
}

/** POST /api/calls/{callId}/leave: leaves an active event call. */
export async function leaveCallById(callId) {
  return parse(await request(`/api/calls/${encodeURIComponent(callId)}/leave`, {
    method: 'POST',
  }));
}

/** POST /api/calls/{callId}/end: ends an active event call (host only). */
export async function endCallById(callId) {
  return parse(await request(`/api/calls/${encodeURIComponent(callId)}/end`, {
    method: 'POST',
  }));
}
