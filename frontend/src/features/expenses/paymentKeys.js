// One Idempotency-Key for each payment you're trying to make, sent with POST /api/settlements.
// Every retry of the same payment sends the same key, so expense-service records it only once,
// even when an earlier try failed halfway (recorded, but the answer never arrived).
//
// The key is kept in sessionStorage, so it survives a page reload in the same tab, and forgotten once
// the payment is marked as paid. It also expires after an hour, so a stale key can never be matched
// with a later debt that happens to have the same people and amount.

const PREFIX = 'circleup.paymentKey:';
const LIFETIME_MS = 60 * 60 * 1000;

const storageName = (groupId, debt) =>
  `${PREFIX}${groupId}:${debt.debtorId}:${debt.creditorId}:${Number(debt.amount).toFixed(2)}`;

/** The key to send for this payment: the saved one if there is a recent one, otherwise a new one. */
export function paymentKeyFor(groupId, debt) {
  const name = storageName(groupId, debt);
  try {
    const saved = JSON.parse(sessionStorage.getItem(name));
    if (saved?.key && Date.now() - saved.createdAt < LIFETIME_MS) return saved.key;
  } catch {
    // Nothing saved, or storage is unavailable (private mode): a new key still protects this attempt
  }
  const key = crypto.randomUUID();
  try {
    sessionStorage.setItem(name, JSON.stringify({ key, createdAt: Date.now() }));
  } catch {
    // As above
  }
  return key;
}

/** Call once the payment is marked as paid: the next payment between these people gets a new key. */
export function forgetPaymentKey(groupId, debt) {
  try {
    sessionStorage.removeItem(storageName(groupId, debt));
  } catch {
    // Storage unavailable: nothing was saved
  }
}
