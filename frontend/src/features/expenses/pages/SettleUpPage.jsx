import { useCallback, useState } from 'react';
import { Link, useOutletContext } from 'react-router';
import { postGroupActivity } from '../../chat/api.js';
import { getDebts, markPaymentAsPaid, recordPayment } from '../api.js';
import { forgetPaymentKey, paymentKeyFor } from '../paymentKeys.js';
import { describeError, GROUP_GONE } from '../errors.js';
import { useAuthRedirect, useLoad } from '../hooks.js';
import { formatMoney } from '../format.js';
import Avatar from '../components/Avatar.jsx';
import { ArrowRightIcon, CheckIcon, PlusIcon } from '../components/Icons.jsx';
import { Empty, LoadError, Loading } from '../components/States.jsx';

const keyOf = (debt) => `${debt.debtorId}-${debt.creditorId}`;

// The simplified debts: the fewest payments that settle the whole group. Marking one as paid
// records the payment (POST /api/settlements) and then completes it (PATCH …/status), because
// only completed payments change the balances. The POST carries an Idempotency-Key (paymentKeys.js),
// so trying again after a failure never records the same payment twice.
export default function SettleUpPage() {
  const { session, groupId, group, base, nameFor, myId } = useOutletContext();
  const realNameFor = (userId) => {
    const id = String(userId ?? '').toLowerCase();
    const member = group?.members?.find((m) => String(m.userId ?? '').toLowerCase() === id);
    if (member?.name) return member.name;
    if (id === myId && session?.name) return session.name;
    return nameFor(userId);
  };
  const onAuthError = useAuthRedirect();

  const load = useCallback(() => getDebts(session.token, groupId), [session.token, groupId]);
  const { data: debts, error, reload } = useLoad(load);

  const [confirmKey, setConfirmKey] = useState(null);
  const [busyKey, setBusyKey] = useState(null);
  const [notice, setNotice] = useState('');
  const [actionError, setActionError] = useState('');

  async function markAsPaid(debt) {
    setBusyKey(keyOf(debt));
    setNotice('');
    setActionError('');
    let recorded = null;
    try {
      recorded = await recordPayment(
        session.token,
        { groupId, paidBy: debt.debtorId, paidTo: debt.creditorId, amount: Number(debt.amount) },
        // The same key on every try of this payment, so a retry never records it twice
        { idempotencyKey: paymentKeyFor(groupId, debt) },
      );
      await markPaymentAsPaid(session.token, recorded.settlementId);
      forgetPaymentKey(groupId, debt);
      const payerName = realNameFor(debt.debtorId);
      const payeeName = realNameFor(debt.creditorId);
      // Publish settlement activity message to group chat after settlement is marked completed.
      try {
        await postGroupActivity(groupId, {
          type: 'SETTLEMENT_ACTIVITY',
          referenceId: recorded.settlementId,
          content: `${payerName} settled up with ${payeeName}.`,
          metadata: {
            amount: Number(debt.amount),
            paidById: debt.debtorId,
            paidByName: payerName,
            paidToId: debt.creditorId,
            paidToName: payeeName,
          },
        });
      } catch {
        // Non-fatal: settlement is already completed and notifications were sent by expense-service.
      }
      setNotice(`Marked as paid: ${payerName} paid ${payeeName} ${formatMoney(debt.amount)}.`);
      setConfirmKey(null);
      reload();
    } catch (err) {
      if (onAuthError(err)) return;
      setActionError(
        recorded
          ? "The payment was recorded, but it couldn't be marked as paid. Try again: it won't be recorded twice."
          : describeError(err, {
              400: "This payment couldn't be recorded. Reload the page to get the latest debts, then try again.",
              403: "You can't record payments in this group.",
              404: GROUP_GONE,
              409: 'Something changed in the group just now. Reload the page and try again.',
            }),
      );
      if (recorded) reload();
    } finally {
      setBusyKey(null);
    }
  }

  return (
    <section className="exp-section" aria-labelledby="settle-heading">
      <div className="exp-section__top">
        <h2 id="settle-heading" className="exp-label">Settle up</h2>
        <Link className="exp-more" to={`${base}/payments`}>Payment history</Link>
      </div>
      <p className="exp-muted">The fewest payments that settle everyone's debts in this group. You can mark the ones you pay or receive.</p>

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

      {error ? (
        <LoadError message={describeError(error, { 404: GROUP_GONE }, "We couldn't work out the payments.")} onRetry={reload} />
      ) : !debts ? (
        <Loading>Working out the payments…</Loading>
      ) : debts.length === 0 ? (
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
          {debts.map((debt) => {
            const key = keyOf(debt);
            const mine = debt.debtorId === myId || debt.creditorId === myId;
            const payer = nameFor(debt.debtorId);
            const payee = nameFor(debt.creditorId);
            return (
              <li key={key} className={`exp-card exp-settle${mine ? ' exp-card--mine' : ''}`}>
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

                {/* Only the two people in a payment may mark it as paid (expense-service answers 403 to others) */}
                {!mine ? null : confirmKey === key ? (
                  <div className="exp-confirm exp-confirm--inline" role="group" aria-label="Confirm payment">
                    <p>
                      Mark {formatMoney(debt.amount)} from {payer} to {payee} as paid?
                    </p>
                    <div className="exp-actions">
                      <button type="button" className="button button--small" onClick={() => markAsPaid(debt)} disabled={busyKey === key}>
                        {busyKey === key ? 'Marking as paid…' : 'Mark as paid'}
                      </button>
                      <button type="button" className="button button--small exp-button-outline" onClick={() => setConfirmKey(null)} disabled={busyKey === key}>
                        Cancel
                      </button>
                    </div>
                  </div>
                ) : (
                  <button
                    type="button"
                    className="button button--small exp-button-outline exp-settle__action"
                    onClick={() => setConfirmKey(key)}
                    disabled={busyKey !== null}
                  >
                    <CheckIcon />
                    Mark as paid
                  </button>
                )}
              </li>
            );
          })}
        </ul>
      )}
    </section>
  );
}
