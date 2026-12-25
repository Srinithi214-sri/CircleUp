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

/** PATCH /notifications/{id}/read: marks one of yours as read and returns it. */
export async function markNotificationRead(token, notificationId) {
  return parse(await request(`/notifications/${encodeURIComponent(notificationId)}/read`, { method: 'PATCH', token }));
}
