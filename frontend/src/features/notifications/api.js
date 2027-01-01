// Calls to notification-service, through the gateway (the /notifications route in api-gateway/apisix.yaml).
import { request } from '../../api.js';

const parse = (text) => (text ? JSON.parse(text) : null);

/**
 * GET /notifications: your 50 newest, newest first.
 * Each one: { id, senderId, groupId, type: "EXPENSE" | "EVENT", message, referenceId, read, createdAt }
 */
export async function getNotifications(token) {
  return parse(await request('/notifications', { token }));
}

/** PATCH /notifications/read: marks all of yours as read. */
export async function markAllNotificationsRead(token) {
  await request('/notifications/read', { method: 'PATCH', token });
}

/** PATCH /notifications/groups/{groupId}/read: marks everything about one circle as read. */
export async function markGroupNotificationsRead(token, groupId) {
  await request(`/notifications/groups/${encodeURIComponent(groupId)}/read`, { method: 'PATCH', token });
}

/** GET /notifications/preferences: { disabledTypes: ["CHAT", ...], mutedGroupIds: [...] } */
export async function getPreferences(token) {
  return parse(await request('/notifications/preferences', { token }));
}

/** PUT /notifications/preferences/disabled-types: replaces the types you've turned off. */
export async function setDisabledTypes(token, disabledTypes) {
  return parse(await request('/notifications/preferences/disabled-types', { method: 'PUT', body: { disabledTypes }, token }));
}

/** PUT or DELETE /notifications/preferences/muted-groups/{groupId}: mutes or unmutes a circle. */
export async function setGroupMuted(token, groupId, muted) {
  await request(`/notifications/preferences/muted-groups/${encodeURIComponent(groupId)}`, {
    method: muted ? 'PUT' : 'DELETE',
    token,
  });
}

/** GET /notifications/push/public-key: the key to subscribe with, or null when the server has no pop-ups. */
export async function getPushKey(token) {
  return parse(await request('/notifications/push/public-key', { token })).publicKey;
}

/** PUT /notifications/push/subscription: this browser's pop-ups go to you from now on. */
export async function savePushSubscription(token, subscription) {
  await request('/notifications/push/subscription', { method: 'PUT', body: subscription, token });
}

/** DELETE /notifications/push/subscription: no more pop-ups to this browser. */
export async function deletePushSubscription(token, endpoint) {
  await request('/notifications/push/subscription', { method: 'DELETE', body: { endpoint }, token });
}

/** PATCH /notifications/{id}/read: marks one of yours as read and returns it. */
export async function markNotificationRead(token, notificationId) {
  return parse(await request(`/notifications/${encodeURIComponent(notificationId)}/read`, { method: 'PATCH', token }));
}
