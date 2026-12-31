// Calls for the expense screens. Every path is one that expense-service (or group-service, for the
// member list) really exposes through the gateway; see api-gateway/apisix.yaml.
import { request } from '../../api.js';

const parse = (text) => (text ? JSON.parse(text) : null);
const id = (value) => encodeURIComponent(value);

/** GET /groups/{id}: the group's name, owner and members (with names). Members only. */
export async function getGroup(token, groupId) {
  return parse(await request(`/groups/${id(groupId)}`, { token }));
}

/** GET /api/expenses/group/{groupId}?page&size: newest expense date first. size is 1 to 100. */
export async function getGroupExpenses(token, groupId, { page = 0, size = 10 } = {}) {
  return parse(await request(`/api/expenses/group/${id(groupId)}?page=${page}&size=${size}`, { token }));
}

/** GET /api/expenses/{expenseId} */
export async function getExpense(token, expenseId) {
  return parse(await request(`/api/expenses/${id(expenseId)}`, { token }));
}

/** POST /api/expenses: answers 201 with the saved expense. */
export async function createExpense(token, body) {
  return parse(await request('/api/expenses', { method: 'POST', body, token }));
}

/** PUT /api/expenses/{expenseId}: the expense's creator or the group owner only. */
export async function updateExpense(token, expenseId, body) {
  return parse(await request(`/api/expenses/${id(expenseId)}`, { method: 'PUT', body, token }));
}

/** DELETE /api/expenses/{expenseId}: answers 204. The expense's creator or the group owner only. */
export async function deleteExpense(token, expenseId) {
  await request(`/api/expenses/${id(expenseId)}`, { method: 'DELETE', token });
}

/** GET /api/expenses/group/{groupId}/balances: what each member paid, owes and their net balance. */
export async function getBalances(token, groupId) {
  return parse(await request(`/api/expenses/group/${id(groupId)}/balances`, { token }));
}

/** GET /api/expenses/group/{groupId}/debts: the simplified list of who pays whom. */
export async function getDebts(token, groupId) {
  return parse(await request(`/api/expenses/group/${id(groupId)}/debts`, { token }));
}

/** GET /api/settlements/group/{groupId}?page&size: payments, newest first. size is 1 to 100. */
export async function getGroupSettlements(token, groupId, { page = 0, size = 20 } = {}) {
  return parse(await request(`/api/settlements/group/${id(groupId)}?page=${page}&size=${size}`, { token }));
}

/**
 * POST /api/settlements: starts a payment attempt as PENDING. Only the payer (paidBy) can, and it
 * only counts in balances once the receiver confirms it (SETTLED). Sending the same idempotencyKey
 * again returns the attempt already started instead of a second one; the key of a cancelled attempt
 * answers 409, so a new attempt needs a new key.
 */
export async function recordPayment(token, body, { idempotencyKey } = {}) {
  return parse(await request('/api/settlements', {
    method: 'POST',
    body,
    token,
    headers: idempotencyKey ? { 'Idempotency-Key': idempotencyKey } : undefined,
  }));
}

/** POST /api/settlements/{id}/claim: the payer says they have paid. PENDING -> CLAIMED; the receiver is notified. */
export async function claimPayment(token, settlementId) {
  return parse(await request(`/api/settlements/${id(settlementId)}/claim`, { method: 'POST', token }));
}

/** POST /api/settlements/{id}/confirm: the receiver got the money. CLAIMED -> SETTLED; now it counts. */
export async function confirmPayment(token, settlementId) {
  return parse(await request(`/api/settlements/${id(settlementId)}/confirm`, { method: 'POST', token }));
}

/** POST /api/settlements/{id}/cancel: the receiver didn't get it. CLAIMED -> CANCELLED; the payer is notified. */
export async function cancelPayment(token, settlementId) {
  return parse(await request(`/api/settlements/${id(settlementId)}/cancel`, { method: 'POST', token }));
}
