// Calls for the circle screens. "Circle" is what the app calls a group; group-service and its URLs say "group".
// Every path is one group-service really exposes through the gateway (route "group-service" in
// api-gateway/apisix.yaml). Who may do what is decided by group-service, not here: the screens only
// hide buttons that would be refused anyway.
import { request } from '../../api.js';

const parse = (text) => (text ? JSON.parse(text) : null);
const id = (value) => encodeURIComponent(value);

/** GET /groups?page&size: the circles you belong to, as { items: [{ groupId, groupName, groupDescription, myRole, memberCount }], totalItems }. size is 1 to 50. */
export async function getMyCircles(token) {
  return parse(await request('/groups?page=0&size=50', { token }));
}

/** GET /groups/{id}: name, description, owner, createdAt and members [{ userId, name, role, joinedAt }]. Members only (404 for anyone else). */
export async function getCircle(token, groupId) {
  return parse(await request(`/groups/${id(groupId)}`, { token }));
}

/** POST /groups: you become the owner. */
export async function createCircle(token, { groupName, groupDescription }) {
  return parse(await request('/groups', { method: 'POST', token, body: { groupName, groupDescription } }));
}

/** PATCH /groups/{id}: owner and admins. An empty description removes it. */
export async function updateCircle(token, groupId, { groupName, groupDescription }) {
  return parse(await request(`/groups/${id(groupId)}`, { method: 'PATCH', token, body: { groupName, groupDescription } }));
}

/** DELETE /groups/{id}: the owner only. */
export async function deleteCircle(token, groupId) {
  await request(`/groups/${id(groupId)}`, { method: 'DELETE', token });
}

/** POST /groups/join: 404 when no circle has that code, 409 when you're already in it or it's full. */
export async function joinCircle(token, inviteCode) {
  return parse(await request('/groups/join', { method: 'POST', token, body: { inviteCode } }));
}

/** GET /groups/{id}/invite: { inviteCode }. Owner and admins only. */
export async function getInviteCode(token, groupId) {
  return parse(await request(`/groups/${id(groupId)}/invite`, { token }));
}

/** POST /groups/{id}/invite: a new code; the old one stops working. Owner and admins only. */
export async function renewInviteCode(token, groupId) {
  return parse(await request(`/groups/${id(groupId)}/invite`, { method: 'POST', token }));
}

/** PATCH /groups/{id}/members/{userId}: role is ADMIN or MEMBER. The owner only. */
export async function changeRole(token, groupId, userId, role) {
  return parse(await request(`/groups/${id(groupId)}/members/${id(userId)}`, { method: 'PATCH', token, body: { role } }));
}

/** PATCH /groups/{id}/owner: hands the circle to another member. The owner only. */
export async function handOver(token, groupId, newOwnerId) {
  return parse(await request(`/groups/${id(groupId)}/owner`, { method: 'PATCH', token, body: { newOwnerId } }));
}

/** DELETE /groups/{id}/members/{userId}: your own id leaves the circle; someone else's removes them. */
export async function removeMember(token, groupId, userId) {
  await request(`/groups/${id(groupId)}/members/${id(userId)}`, { method: 'DELETE', token });
}
