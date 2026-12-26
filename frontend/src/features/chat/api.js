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
