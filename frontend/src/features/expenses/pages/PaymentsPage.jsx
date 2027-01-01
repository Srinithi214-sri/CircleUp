import { useCallback, useState } from 'react';
import { Link, useOutletContext, useSearchParams } from 'react-router';
import { claimPayment, getGroupSettlements } from '../api.js';
import { describeError, GROUP_GONE } from '../errors.js';
import { useAuthRedirect, useLoad } from '../hooks.js';
import { formatDateTime, formatMoney } from '../format.js';
import { isSettled, SETTLEMENT_ERRORS, STATUS_LABELS } from '../settlements.js';
import Avatar from '../components/Avatar.jsx';
import ConfirmPaymentActions from '../components/ConfirmPaymentActions.jsx';
import Pagination from '../components/Pagination.jsx';
import { CheckIcon } from '../components/Icons.jsx';
import { Empty, LoadError, Loading } from '../components/States.jsx';

const PAGE_SIZE = 20;
const lower = (value) => String(value ?? '').toLowerCase();

// "Asha paid you", "Asha says they paid Ravi", "You to Ravi": what happened, in the payment's status
function describePayment(payment, payer, payee) {
  const to = payee === 'You' ? 'you' : payee;
  if (isSettled(payment.status)) return `${payer} paid ${to}`;
  if (payment.status === 'CLAIMED') {
    return payer === 'You' ? `You marked a payment to ${to} as paid` : `${payer} says they paid ${to}`;
  }
  return `${payer} to ${to}`;
}

// Every payment attempt in the group, newest first, including cancelled ones. The person paying can
// mark a PENDING attempt as paid here (CLAIMED); the person being paid answers a CLAIMED one with
// Received (SETTLED) or Cancel (CANCELLED). Only settled payments count in the balances.
export default function PaymentsPage() {
  const { session, groupId, base, nameFor, fullNameFor, myId } = useOutletContext();
  const onAuthError = useAuthRedirect();
  const [params, setParams] = useSearchParams();
  const pageIndex = Math.max(0, (Number.parseInt(params.get('page'), 10) || 1) - 1);

  const load = useCallback(
    () => getGroupSettlements(session.token, groupId, { page: pageIndex, size: PAGE_SIZE }),
    [session.token, groupId, pageIndex],
  );
  const { data: page, error, reload } = useLoad(load);

  const [busyId, setBusyId] = useState(null);
  const [notice, setNotice] = useState('');
  const [actionError, setActionError] = useState('');

  async function markAsPaid(payment) {
    if (busyId) return;
    setBusyId(payment.settlementId);
    setNotice('');
    setActionError('');
    try {
      await claimPayment(session.token, payment.settlementId);
      setNotice(`Marked as paid. ${nameFor(payment.paidTo)} has been asked to confirm they received it.`);
      reload();
    } catch (err) {
      if (onAuthError(err)) return;
      setActionError(describeError(err, SETTLEMENT_ERRORS.claim));
      if (err.status === 409) reload();
    } finally {
      setBusyId(null);
    }
  }

  const answered = useCallback(
    (updated, kind) => {
      setActionError('');
      setNotice(
        kind === 'confirm'
          ? 'Payment confirmed. The balances are updated.'
          : `Payment cancelled: it wasn't confirmed in CircleUp, and ${nameFor(updated.paidBy)} has been asked to check it and try again. ` +
              'This doesn’t reverse any UPI transfer.',
      );
      reload();
    },
    [nameFor, reload],
  );

  const goTo = (index) => {
    setParams(index === 0 ? {} : { page: String(index + 1) });
    window.scrollTo({ top: 0 });
  };

  return (
    <section className="exp-section" aria-labelledby="payments-heading">
      <h2 id="payments-heading" className="exp-label">Payments</h2>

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
        <LoadError message={describeError(error, { 404: GROUP_GONE }, "We couldn't load the payments.")} onRetry={reload} />
      ) : !page ? (
        <Loading>Loading payments…</Loading>
      ) : page.content.length === 0 ? (
        pageIndex > 0 ? (
          <Empty action={<button type="button" className="button button--small" onClick={() => goTo(0)}>Go to the first page</button>}>
            There are no payments on this page.
          </Empty>
        ) : (
          <Empty action={<Link className="button button--small" to={`${base}/settle`}>Settle up</Link>}>
            Payments you and others make in this group will appear here.
          </Empty>
        )
      ) : (
        <>
          <ul className="exp-cards">
            {page.content.map((payment) => {
              const iPay = lower(payment.paidBy) === myId;
              const iReceive = lower(payment.paidTo) === myId;
              const payer = nameFor(payment.paidBy);
              const payee = nameFor(payment.paidTo);
              return (
                <li key={payment.settlementId} className={`exp-card${iPay || iReceive ? ' exp-card--mine' : ''}`}>
                  <div className="exp-payment">
                    <Avatar name={payer} />
                    <div className="exp-payment__body">
                      <p className="exp-payment__who">{describePayment(payment, payer, payee)}</p>
                      <p className="exp-payment__meta">
                        {formatDateTime(payment.createdAt)} ·{' '}
                        <span className={`exp-status exp-status--${payment.status.toLowerCase()}`}>
                          {STATUS_LABELS[payment.status] ?? payment.status}
                        </span>
                      </p>
                    </div>
                    <div className="exp-payment__side">
                      <span className="exp-amount">{formatMoney(payment.amount)}</span>
                      {iPay && payment.status === 'PENDING' && (
                        <button
                          type="button"
                          className="button button--small exp-button-outline"
                          onClick={() => markAsPaid(payment)}
                          disabled={busyId !== null}
                        >
                          <CheckIcon />
                          {busyId === payment.settlementId ? 'Marking as paid…' : 'Mark as paid'}
                        </button>
                      )}
                    </div>
                  </div>
                  {iPay && payment.status === 'CLAIMED' && (
                    <p className="exp-muted exp-attempt">{payee} needs to confirm they received it.</p>
                  )}
                  {iReceive && payment.status === 'CLAIMED' && (
                    <ConfirmPaymentActions
                      payment={payment}
                      token={session.token}
                      groupId={groupId}
                      payerName={fullNameFor(payment.paidBy)}
                      payeeName={fullNameFor(payment.paidTo)}
                      payerLabel={payer}
                      onChanged={answered}
                    />
                  )}
                </li>
              );
            })}
          </ul>
          <Pagination page={page} onChange={goTo} label="Payment pages" />
        </>
      )}
    </section>
  );
}
