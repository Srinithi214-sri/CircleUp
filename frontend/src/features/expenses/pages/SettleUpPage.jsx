import { useCallback, useState } from 'react';
import { Link, useOutletContext } from 'react-router';
import { claimPayment, getDebts, getGroupSettlements, recordPayment } from '../api.js';
import { forgetPaymentKey, paymentKeyFor } from '../paymentKeys.js';
import { describeError, GROUP_GONE } from '../errors.js';
import { useAuthRedirect, useLoad } from '../hooks.js';
import { formatDateTime, formatMoney } from '../format.js';
import { sameAmount, samePair, SETTLEMENT_ERRORS } from '../settlements.js';
import Avatar from '../components/Avatar.jsx';
import ConfirmPaymentActions from '../components/ConfirmPaymentActions.jsx';
import PayViaUpi from '../components/PayViaUpi.jsx';
import { ArrowRightIcon, PlusIcon } from '../components/Icons.jsx';
import { Empty, LoadError, Loading } from '../components/States.jsx';

const keyOf = (debt) => `${debt.debtorId}-${debt.creditorId}`;
const lower = (value) => String(value ?? '').toLowerCase();

// Open payment attempts (PENDING or CLAIMED) are looked for among the newest payments
const RECENT_PAYMENTS = 100;

// The simplified debts: the fewest payments that settle the whole group. They only change once a
// payment is SETTLED, so a payment waiting for confirmation is shown on its debt, not taken off it.
//
// The person who owes opens "Pay via UPI" to see the receiver's own QR code, pays outside CircleUp,
// then taps "Mark as paid": that starts a payment attempt (POST /api/settlements, PENDING) and claims
// it (POST …/claim, CLAIMED), and the receiver is asked to confirm. The receiver answers Received
// (SETTLED) or Cancel (CANCELLED) in "Payments to confirm"; after a cancellation the next "Mark as
// paid" starts a new attempt with a new Idempotency-Key (paymentKeys.js).
export default function SettleUpPage() {
  const { session, groupId, group, base, nameFor, fullNameFor, myId } = useOutletContext();
  const onAuthError = useAuthRedirect();

  const loadDebts = useCallback(() => getDebts(session.token, groupId), [session.token, groupId]);
  const debts = useLoad(loadDebts);
  const loadPayments = useCallback(
    () => getGroupSettlements(session.token, groupId, { page: 0, size: RECENT_PAYMENTS }),
    [session.token, groupId],
  );
  const payments = useLoad(loadPayments);
  const reloadDebts = debts.reload;
  const reloadPayments = payments.reload;
  const refresh = useCallback(() => {
    reloadDebts();
    reloadPayments();
  }, [reloadDebts, reloadPayments]);

  const [openKey, setOpenKey] = useState(null); // the debt whose "Pay via UPI" panel is open
  const [busyKey, setBusyKey] = useState(null);
  const [notice, setNotice] = useState('');
  const [actionError, setActionError] = useState('');

  const recent = payments.data?.content ?? [];
  const claimed = recent.filter((p) => p.status === 'CLAIMED');
  const pending = recent.filter((p) => p.status === 'PENDING');
  const toConfirm = claimed.filter((p) => lower(p.paidTo) === myId);

  // POST /api/settlements with this attempt's key. A 409 means the saved key belonged to an attempt
  // that was cancelled since: forget it and start the new attempt with a new key.
  async function startAttempt(debt) {
    const body = { groupId, paidBy: debt.debtorId, paidTo: debt.creditorId, amount: Number(debt.amount) };
    const send = () => recordPayment(session.token, body, { idempotencyKey: paymentKeyFor(groupId, debt) });
    let started;
    try {
      started = await send();
    } catch (err) {
      if (err.status !== 409) throw err;
      forgetPaymentKey(groupId, debt);
      started = await send();
    }
    forgetPaymentKey(groupId, debt); // the attempt exists now; the next one gets a new key
    return started;
  }

  async function markAsPaid(debt) {
    if (busyKey) return;
    setBusyKey(keyOf(debt));
    setNotice('');
    setActionError('');
    // An attempt started earlier whose claim didn't go through is claimed now instead of a new one
    let attempt = pending.find((p) => samePair(p, debt.debtorId, debt.creditorId) && sameAmount(p.amount, debt.amount));
    try {
      if (!attempt) attempt = await startAttempt(debt);
      const result = await claimPayment(session.token, attempt.settlementId);
      setNotice(
        `Marked as paid. ${nameFor(debt.creditorId)} has been asked to confirm they received ${formatMoney(result.amount)}; ` +
          'it counts in the balances once they do.',
      );
      setOpenKey(null);
      refresh();
    } catch (err) {
      if (onAuthError(err)) return;
      setActionError(
        attempt
          ? describeError(err, SETTLEMENT_ERRORS.claim, "This payment couldn't be marked as paid. Try again: it won't be recorded twice.")
          : describeError(err, SETTLEMENT_ERRORS.start),
      );
      if (attempt) refresh();
    } finally {
      setBusyKey(null);
    }
  }

  const answered = useCallback(
    (updated, kind) => {
      const payer = nameFor(updated.paidBy);
      setActionError('');
      setNotice(
        kind === 'confirm'
          ? `Payment confirmed: ${payer} paid you ${formatMoney(updated.amount)}. The balances are updated.`
          : `Payment cancelled: it wasn't confirmed in CircleUp, and ${payer} has been asked to check the payment and try again. ` +
              'This doesn’t reverse any UPI transfer.',
      );
      refresh();
    },
    [nameFor, refresh],
  );

  const error = debts.error;

  return (
    <section className="exp-section" aria-labelledby="settle-heading">
      <div className="exp-section__top">
        <h2 id="settle-heading" className="exp-label">Settle up</h2>
        <Link className="exp-more" to={`${base}/payments`}>Payment history</Link>
      </div>
      <p className="exp-muted">
        The fewest payments that settle everyone’s debts in this group. A payment only counts once the person
        being paid confirms they received it.
      </p>

      {notice && (
        <p className="banner banner--info" role="status">
          {notice}
        </p>
      )}
      {actionError && (
        <p className="banner banner--error" role="alert">
          {actionError}
        </p>
      )}
      {payments.error && (
        <p className="banner banner--error" role="alert">
          {describeError(payments.error, { 404: GROUP_GONE }, "We couldn't load the payments waiting for confirmation.")}{' '}
          <button type="button" className="exp-link-button" onClick={reloadPayments}>Try again</button>
        </p>
      )}

      {toConfirm.length > 0 && (
        <div className="exp-section" aria-labelledby="confirm-heading">
          <h3 id="confirm-heading" className="exp-label">Payments to confirm</h3>
          <ul className="exp-cards">
            {toConfirm.map((payment) => {
              const payer = nameFor(payment.paidBy);
              return (
                <li key={payment.settlementId} className="exp-card exp-settle">
                  <div className="exp-settle__row">
                    <span className="exp-debt__people">
                      <Avatar name={payer} size="small" />
                      <span>{payer} says they paid you</span>
                    </span>
                    <span className="exp-amount">{formatMoney(payment.amount)}</span>
                  </div>
                  <p className="exp-muted exp-attempt">
                    {group.groupName} · {formatDateTime(payment.createdAt)} ·{' '}
                    <span className="exp-status exp-status--claimed">Waiting for your confirmation</span>
                  </p>
                  <ConfirmPaymentActions
                    payment={payment}
                    token={session.token}
                    groupId={groupId}
                    payerName={fullNameFor(payment.paidBy)}
                    payeeName={fullNameFor(payment.paidTo)}
                    payerLabel={payer}
                    onChanged={answered}
                  />
                </li>
              );
            })}
          </ul>
        </div>
      )}

      {error ? (
        <LoadError message={describeError(error, { 404: GROUP_GONE }, "We couldn't work out the payments.")} onRetry={reloadDebts} />
      ) : !debts.data ? (
        <Loading>Working out the payments…</Loading>
      ) : debts.data.length === 0 ? (
        <Empty
          action={
            <Link className="button button--small" to={`${base}/new`}>
              <PlusIcon />
              Add expense
            </Link>
          }
        >
          Everyone is settled up. Payments to make will appear here after someone adds an expense.
        </Empty>
      ) : (
        <ul className="exp-cards">
          {debts.data.map((debt) => {
            const key = keyOf(debt);
            const iOwe = lower(debt.debtorId) === myId;
            const owedToMe = lower(debt.creditorId) === myId;
            const payer = nameFor(debt.debtorId);
            const payee = nameFor(debt.creditorId);
            const waiting = claimed.find((p) => samePair(p, debt.debtorId, debt.creditorId));
            return (
              <li key={key} className={`exp-card exp-settle${iOwe || owedToMe ? ' exp-card--mine' : ''}`}>
                <div className="exp-settle__row">
                  <span className="exp-debt__people">
                    <Avatar name={payer} size="small" />
                    <span>{payer}</span>
                    <ArrowRightIcon className="exp-debt__arrow" />
                    <span className="exp-visually-hidden">{payer === 'You' ? 'pay' : 'pays'}</span>
                    <Avatar name={payee} size="small" />
                    <span>{payee}</span>
                  </span>
                  <span className="exp-amount">{formatMoney(debt.amount)}</span>
                </div>

                {waiting ? (
                  <p className="exp-muted exp-attempt">
                    <span className="exp-status exp-status--claimed">Waiting for confirmation</span>
                    {' · '}
                    {iOwe
                      ? `You marked ${formatMoney(waiting.amount)} as paid. ${payee} needs to confirm they received it.`
                      : owedToMe
                        ? `${payer} says they paid ${formatMoney(waiting.amount)}. Confirm it above.`
                        : `${payer} marked ${formatMoney(waiting.amount)} as paid; ${payee} hasn’t confirmed it yet.`}
                  </p>
                ) : iOwe ? (
                  openKey === key ? (
                    <PayViaUpi
                      groupId={groupId}
                      creditorId={debt.creditorId}
                      creditorName={payee}
                      amount={debt.amount}
                      busy={busyKey === key}
                      onMarkPaid={() => markAsPaid(debt)}
                      onClose={() => setOpenKey(null)}
                    />
                  ) : (
                    <button
                      type="button"
                      className="button button--small exp-button-outline exp-settle__action"
                      onClick={() => setOpenKey(key)}
                      disabled={busyKey !== null}
                    >
                      Pay via UPI
                    </button>
                  )
                ) : owedToMe ? (
                  <p className="exp-muted exp-attempt">Waiting for {payer} to pay you.</p>
                ) : null}
              </li>
            );
          })}
        </ul>
      )}
    </section>
  );
}
