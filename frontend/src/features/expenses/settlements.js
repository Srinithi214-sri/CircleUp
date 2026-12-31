// Payment attempts as expense-service keeps them: PENDING (started) -> CLAIMED (the payer says they
// paid) -> SETTLED (the receiver confirmed it arrived), or CLAIMED -> CANCELLED (the receiver did not
// confirm it). Only SETTLED payments count in balances and debts; COMPLETED is the same as SETTLED,
// from before the confirmation step existed.
import { postGroupActivity } from '../chat/api.js';
import { GROUP_GONE } from './errors.js';

export const STATUS_LABELS = {
  PENDING: 'Not marked as paid yet',
  CLAIMED: 'Waiting for confirmation',
  SETTLED: 'Settled',
  COMPLETED: 'Settled',
  CANCELLED: 'Cancelled: not confirmed',
};

export const isSettled = (status) => status === 'SETTLED' || status === 'COMPLETED';

const lower = (value) => String(value ?? '').toLowerCase();
const cents = (amount) => Math.round(Number(amount) * 100);

/** The same two people, in the same direction (ids compared case-insensitively). */
export function samePair(payment, debtorId, creditorId) {
  return lower(payment.paidBy) === lower(debtorId) && lower(payment.paidTo) === lower(creditorId);
}

/** Whether two amounts are the same to the paisa. */
export const sameAmount = (a, b) => cents(a) === cents(b);

// What each status code means for each action; describeError() handles 0, 429, 5xx and 503
const NOT_THERE = "This payment doesn't exist any more, or you're no longer in this group.";
const MOVED_ON = 'This payment changed just now (it may have been confirmed or cancelled). Reload the page to see its latest status.';

export const SETTLEMENT_ERRORS = {
  start: {
    400: "This payment couldn't be started. Reload the page to get the latest debts, then try again.",
    403: 'Only the person who owes this money can pay it.',
    404: GROUP_GONE,
    409: 'Something changed in the group just now. Reload the page and try again.',
    422: 'Something went wrong with this payment attempt. Reload the page and try again.',
  },
  claim: {
    400: "This payment can't be marked as paid. Reload the page to see its latest status.",
    403: 'Only the person paying can mark this payment as paid.',
    404: NOT_THERE,
    409: MOVED_ON,
  },
  confirm: {
    400: "This payment can't be confirmed. Reload the page to see its latest status.",
    403: 'Only the person being paid can confirm this payment.',
    404: NOT_THERE,
    409: MOVED_ON,
  },
  cancel: {
    400: "This payment can't be cancelled. Reload the page to see its latest status.",
    403: 'Only the person being paid can cancel this payment.',
    404: NOT_THERE,
    409: MOVED_ON,
  },
};

/**
 * Posts "Asha settled up with Ravi." to the group chat. Only call it once the receiver's
 * confirmation has been accepted (the payment is SETTLED): a claimed payment is never announced.
 * Never throws: the payment is settled whatever happens to the chat message.
 */
export async function announceSettled(groupId, payment, payerName, payeeName) {
  try {
    await postGroupActivity(groupId, {
      type: 'SETTLEMENT_ACTIVITY',
      referenceId: payment.settlementId,
      content: `${payerName} settled up with ${payeeName}.`,
      metadata: {
        amount: Number(payment.amount),
        paidById: payment.paidBy,
        paidByName: payerName,
        paidToId: payment.paidTo,
        paidToName: payeeName,
      },
    });
  } catch {
    // Non-fatal, as for expenses: the payment itself is already settled
  }
}
