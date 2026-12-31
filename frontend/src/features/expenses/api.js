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
 * POST /api/settlements: records a payment as PENDING. It only counts once marked as paid.
 * Sending the same idempotencyKey again returns the payment already recorded instead of a second one.
 */
export async function recordPayment(token, body, { idempotencyKey } = {}) {
  return parse(await request('/api/settlements', {
    method: 'POST',
    body,
    token,
    headers: idempotencyKey ? { 'Idempotency-Key': idempotencyKey } : undefined,
  }));
}

/** PATCH /api/settlements/{id}/status?status=COMPLETED: marks a payment as paid. */
export async function markPaymentAsPaid(token, settlementId) {
  return parse(await request(`/api/settlements/${id(settlementId)}/status?status=COMPLETED`, {
    method: 'PATCH',
    token,
  }));
}
