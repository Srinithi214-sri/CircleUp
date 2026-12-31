// Calls to chat-service through APISIX (routes "chat-history" and "chat-summaries").
// Shared request() automatically attaches Authorization: Bearer <accessToken> and handles refresh.
import { request } from '../../api.js';

const parse = (text) => (text ? JSON.parse(text) : null);

/**
 * GET /groups/{groupId}/messages?beforeId&afterId&limit
 * Returns { messages, oldestId, newestId, limit, hasMore } ordered oldest-first.
 */
export async function getGroupMessages(groupId, { beforeId, afterId, limit = 50 } = {}) {
  const params = new URLSearchParams();
  if (beforeId != null) params.set('beforeId', String(beforeId));
  if (afterId != null) params.set('afterId', String(afterId));
  if (limit != null) params.set('limit', String(limit));
  const query = params.toString();
  const path = `/groups/${encodeURIComponent(groupId)}/messages${query ? `?${query}` : ''}`;
  return parse(await request(path));
}

/**
 * PATCH /groups/{groupId}/messages/{messageId}
 */
export async function editGroupMessage(groupId, messageId, content) {
  return parse(await request(
    `/groups/${encodeURIComponent(groupId)}/messages/${encodeURIComponent(messageId)}`,
    { method: 'PATCH', body: { content } },
  ));
}

/**
 * DELETE /groups/{groupId}/messages/{messageId} (soft delete tombstone)
 */
export async function deleteGroupMessage(groupId, messageId) {
  return parse(await request(
    `/groups/${encodeURIComponent(groupId)}/messages/${encodeURIComponent(messageId)}`,
    { method: 'DELETE' },
  ));
}

/**
 * POST /groups/{groupId}/messages/{messageId}/reports
 */
export async function reportGroupMessage(groupId, messageId, { reason, details }) {
  return parse(await request(
    `/groups/${encodeURIComponent(groupId)}/messages/${encodeURIComponent(messageId)}/reports`,
    { method: 'POST', body: { reason, details } },
  ));
}

/**
 * GET /groups/{groupId}/reports/mine
 */
export async function getMyGroupReports(groupId) {
  return parse(await request(`/groups/${encodeURIComponent(groupId)}/reports/mine`));
}

/**
 * GET /moderation/reports?status&limit (platform ADMIN only)
 */
export async function listModerationReports({ status, limit = 50 } = {}) {
  const params = new URLSearchParams();
  if (status) params.set('status', status);
  if (limit != null) params.set('limit', String(limit));
  const query = params.toString();
  return parse(await request(`/moderation/reports${query ? `?${query}` : ''}`));
}

/**
 * PATCH /moderation/reports/{reportId} (platform ADMIN only)
 */
export async function reviewModerationReport(reportId, { status, resolutionNote, deleteMessage }) {
  return parse(await request(`/moderation/reports/${encodeURIComponent(reportId)}`, {
    method: 'PATCH',
    body: { status, resolutionNote, deleteMessage: Boolean(deleteMessage) },
  }));
}

/**
 * PUT /groups/{groupId}/read
 */
export async function markGroupRead(groupId, lastReadMessageId) {
  return parse(await request(`/groups/${encodeURIComponent(groupId)}/read`, {
    method: 'PUT',
    body: { lastReadMessageId },
  }));
}

/**
 * PUT /groups/{groupId}/delivered
 */
export async function markGroupDelivered(groupId, lastDeliveredMessageId) {
  return parse(await request(`/groups/${encodeURIComponent(groupId)}/delivered`, {
    method: 'PUT',
    body: { lastDeliveredMessageId },
  }));
}

/**
 * GET /groups/{groupId}/read
 */
export async function getGroupReadReceipts(groupId) {
  return parse(await request(`/groups/${encodeURIComponent(groupId)}/read`));
}

/**
 * GET /chat/search?q&groupIds&limit&offset
 */
export async function searchChatMessages(query, groupIds, { limit = 20, offset = 0 } = {}) {
  const params = new URLSearchParams();
  params.set('q', query);
  for (const id of groupIds ?? []) {
    if (id) params.append('groupIds', id);
  }
  if (limit != null) params.set('limit', String(limit));
  if (offset != null) params.set('offset', String(offset));
  return parse(await request(`/chat/search?${params.toString()}`));
}

/**
 * POST /chat/summaries with { groupIds }
 * Returns [{ groupId, lastMessage }] for groups the caller belongs to.
 */
export async function getChatSummaries(groupIds) {
  if (!groupIds || groupIds.length === 0) return [];
  return parse(await request('/chat/summaries', {
    method: 'POST',
    body: { groupIds: groupIds.slice(0, 50) },
  }));
}

/**
 * POST /groups/{groupId}/activity
 * Publishes a structured activity message (EXPENSE_ACTIVITY, SETTLEMENT_ACTIVITY, or EVENT_ACTIVITY)
 * idempotently after the owning microservice saves the record.
 */
export async function postGroupActivity(groupId, { type, referenceId, content, metadata }) {
  return parse(await request(`/groups/${encodeURIComponent(groupId)}/activity`, {
    method: 'POST',
    body: { type, referenceId, content, metadata },
  }));
}
