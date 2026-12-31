// Calls to event-service through APISIX (route "event-service" in api-gateway/apisix.yaml).
import { request } from '../../api.js';

const parse = (text) => (text ? JSON.parse(text) : null);
const unwrap = (text) => {
  const json = parse(text);
  return json && typeof json === 'object' && 'data' in json ? json.data : json;
};

/** POST /groups/{groupId}/events: creates an event in Event Service (returns EventResponse). */
export async function createEvent(groupId, payload) {
  return unwrap(await request(`/groups/${encodeURIComponent(groupId)}/events`, {
    method: 'POST',
    body: payload,
  }));
}

/** GET /events/{eventId}: fetches event details from Event Service. */
export async function getEvent(eventId) {
  return unwrap(await request(`/events/${encodeURIComponent(eventId)}`));
}

/** PUT /api/events/{eventId}: updates/reschedules an event (creator only). */
export async function updateEvent(eventId, payload) {
  return unwrap(await request(`/api/events/${encodeURIComponent(eventId)}`, {
    method: 'PUT',
    body: payload,
  }));
}

/** GET /events/{eventId}/occurrences?count: DST-safe occurrences in the event's time zone. */
export async function getEventOccurrences(eventId, count = 5) {
  return unwrap(await request(`/events/${encodeURIComponent(eventId)}/occurrences?count=${count}`));
}

/** GET /groups/{groupId}/events?page&size: lists events for a group. */
export async function getGroupEvents(groupId, { page = 0, size = 20 } = {}) {
  return unwrap(await request(
    `/groups/${encodeURIComponent(groupId)}/events?page=${page}&size=${size}`,
  ));
}

/** PUT /events/{eventId}/rsvp: submits or updates the caller's RSVP (YES | NO | MAYBE). */
export async function submitRsvp(eventId, status) {
  return unwrap(await request(`/events/${encodeURIComponent(eventId)}/rsvp`, {
    method: 'PUT',
    body: { status },
  }));
}

/**
 * GET /events/{eventId}/rsvps: live poll results from Event Service PostgreSQL.
 * Returns { eventId, yes: [{ userId, status }], no: [...], maybe: [...], summary: { yesCount, noCount, maybeCount, totalCount } }.
 */
export async function getEventPoll(eventId) {
  return unwrap(await request(`/events/${encodeURIComponent(eventId)}/rsvps`));
}
