// Turns an ApiError into words for the person using the app. Raw server messages are never shown:
// expense-service's business rules are reworded below, and everything else gets the message
// written for that action and status.

// expense-service's business rules (400), reworded to say how to fix them
const KNOWN_RULES = {
  'Percentages must total 100': 'The percentages need to add up to 100%.',
  'Exact shares must equal total amount': 'The amounts need to add up to the expense total.',
  'Every participant must be a member of the group':
    'Everyone in the split must be in this group. Reload the page to get the current members.',
  'The payer must be a member of the group':
    'The person who paid must be in this group. Reload the page to get the current members.',
  'The receiver must be a member of the group':
    'The person being paid must be in this group. Reload the page to get the current members.',
  'Duplicate participants are not allowed': 'Each person can only be in the split once.',
  'A cancelled settlement cannot be marked as COMPLETED':
    "This payment was cancelled, so it can't be marked as paid.",
  'Total group balances must equal zero':
    "This group's balances don't add up, so its debts can't be worked out right now.",
};

/** byStatus: the message for each status this action can get, e.g. { 403: '…', 404: '…' }. */
export function describeError(error, byStatus = {}, fallback = "That didn't work. Try again.") {
  const status = error?.status;
  if (status === 503) return "We couldn't check your group membership just now. Try again in a moment.";
  // Offline, rate limited or a server fault: src/api.js has already written these for people
  if (status === 0 || status === 429 || status >= 500) return error.message;
  if (status === 400 && KNOWN_RULES[error.message]) return KNOWN_RULES[error.message];
  return byStatus[status] ?? fallback;
}

export const EXPENSE_GONE = "This expense doesn't exist any more, or it isn't in this group.";

export const GROUP_GONE = "We couldn't find this group. It may have been deleted, or you're no longer a member.";
