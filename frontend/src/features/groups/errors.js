// Turns what group-service answers into something a person can act on. Its own messages are written
// for developers ("User 3f1e... is already a member of group 9a2..."), so each screen picks its own words
// by status code. Anything not listed keeps the general message from api.js.

export const CIRCLE_GONE = 'This circle doesn’t exist any more, or you’re no longer in it.';

/** messages: { 404: '...', 409: '...' } for this one action. */
export function describeError(error, messages = {}) {
  if (!error) return '';
  if (error.status && messages[error.status]) return messages[error.status];
  return error.message || 'Something went wrong. Try again.';
}

/** Joining answers 409 for two different reasons; the detail says which. */
export function describeJoinError(error) {
  if (error?.status === 409) {
    return /full/i.test(error.message)
      ? 'That circle is full (50 members). Ask its owner to make room.'
      : 'You’re already in that circle.';
  }
  return describeError(error, {
    400: 'Enter the invite code you were sent, such as K7QM3XPA9R.',
    404: 'No circle has that invite code. Check it, or ask for a new one: an old code stops working once it’s renewed.',
  });
}

/**
 * Opening a personal invite link. group-service says why in "reason"; for WRONG_ACCOUNT it also gives
 * "sentTo", the address the invite was for, partly hidden (pr***@gmail.com).
 */
export function describeInviteError(error) {
  const reason = error?.data?.reason;
  if (reason === 'WRONG_ACCOUNT') {
    const to = error.data.sentTo;
    return `This invite was sent to ${to || 'a different email address'}. Log in with that address to join.`;
  }
  if (reason === 'USED') return 'This invite has already been used. Each link works once: ask whoever sent it for a new one.';
  if (reason === 'EXPIRED') return 'This invite has expired. Links last 7 days: ask whoever sent it for a new one.';
  return describeError(error, {
    404: 'This invite link doesn’t work. It may have been cancelled or replaced by a newer one: ask for a new invite.',
    409: 'That circle is full (50 members). Ask its owner to make room.',
  });
}

/** Someone else changed the circle in the meantime, so the action no longer applies. */
export const NOT_ALLOWED = 'You can’t do that in this circle any more. Your role may have changed; reload to see the latest.';
