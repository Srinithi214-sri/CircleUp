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

/**
 * POST /groups/{id}/invites with { email } or { phone }: a personal invite link that works once and lasts 7 days.
 * Email: group-service emails the link itself, and only the account with that address can use it.
 * Phone: the answer carries the link, for the inviter to send from their own phone.
 * Answers { inviteId, channel, recipient, invitedByName, createdAt, expiresAt, expired, link? }. Owner and admins only.
 */
export async function createInvite(token, groupId, { email, phone }) {
  return parse(await request(`/groups/${id(groupId)}/invites`, { method: 'POST', token, body: { email, phone } }));
}

/** GET /groups/{id}/invites: the invites nobody has used yet, newest first (without their links). Owner and admins only. */
export async function getInvites(token, groupId) {
  return parse(await request(`/groups/${id(groupId)}/invites`, { token }));
}

/** DELETE /groups/{id}/invites/{inviteId}: the link stops working. Owner and admins only. */
export async function cancelInvite(token, groupId, inviteId) {
  await request(`/groups/${id(groupId)}/invites/${id(inviteId)}`, { method: 'DELETE', token });
}

/**
 * POST /groups/invites/{token}/accept: joins the circle the invite is for and answers with it.
 * Refusals carry a "reason": NOT_FOUND (404), USED or EXPIRED (410), WRONG_ACCOUNT (403, with "sentTo").
 */
export async function acceptInvite(token, inviteToken) {
  return parse(await request(`/groups/invites/${id(inviteToken)}/accept`, { method: 'POST', token }));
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
