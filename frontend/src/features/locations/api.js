// Calls for live location sharing and location pins. Every path is one location-service really exposes
// through the gateway (route "location-service" in api-gateway/apisix.yaml). The user is always the
// logged-in caller, taken from the token by location-service, so no call sends a userId.
import { request } from '../../api.js';

const parse = (text) => (text ? JSON.parse(text) : null);
const id = (value) => encodeURIComponent(value);

/**
 * POST /api/locations/live/sessions: starts sharing your live location with a circle.
 * durationMinutes is 1 to 1440. Returns { sessionId, userId, groupId, startedAt, expiresAt, active }.
 */
export async function startSharing(token, { groupId, durationMinutes }) {
  return parse(await request('/api/locations/live/sessions', { method: 'POST', token, body: { groupId, durationMinutes } }));
}

/**
 * PUT /api/locations/live: your new position while sharing. 404 when you have no active session in that circle.
 * Returns { userId, groupId, latitude, longitude, updatedAt, expiresAt }.
 */
export async function updateLocation(token, { groupId, latitude, longitude }) {
  return parse(await request('/api/locations/live', { method: 'PUT', token, body: { groupId, latitude, longitude } }));
}

/** DELETE /api/locations/live/sessions/{groupId}: stops your sharing in that circle. No body back (204). */
export async function stopSharing(token, groupId) {
  await request(`/api/locations/live/sessions/${id(groupId)}`, { method: 'DELETE', token });
}

/** GET /api/locations/live/groups/{groupId}: everyone sharing right now, as [{ userId, groupId, latitude, longitude, updatedAt, expiresAt }]. Members only. */
export async function getLiveLocations(token, groupId) {
  return parse(await request(`/api/locations/live/groups/${id(groupId)}`, { token }));
}

/**
 * POST /api/locations/pins: shares one position with a circle; it expires after 24 hours.
 * Returns { pinId, userId, groupId, latitude, longitude, createdAt, expiresAt }.
 */
export async function createPin(token, { groupId, latitude, longitude }) {
  return parse(await request('/api/locations/pins', { method: 'POST', token, body: { groupId, latitude, longitude } }));
}

/** GET /api/locations/pins/groups/{groupId}: the circle's pins that haven't expired, as [{ pinId, userId, groupId, latitude, longitude, createdAt, expiresAt }]. Members only. */
export async function getPins(token, groupId) {
  return parse(await request(`/api/locations/pins/groups/${id(groupId)}`, { token }));
}
