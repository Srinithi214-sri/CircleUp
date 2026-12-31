import { useCallback, useState } from 'react';
import { Link, useOutletContext, useSearchParams } from 'react-router';
import { getGroupSettlements, markPaymentAsPaid } from '../api.js';
import { describeError, GROUP_GONE } from '../errors.js';
import { useAuthRedirect, useLoad } from '../hooks.js';
import { formatDateTime, formatMoney } from '../format.js';
import Avatar from '../components/Avatar.jsx';
import Pagination from '../components/Pagination.jsx';
import { CheckIcon } from '../components/Icons.jsx';
import { Empty, LoadError, Loading } from '../components/States.jsx';

const PAGE_SIZE = 20;
const STATUS_LABELS = { PENDING: 'Not paid yet', COMPLETED: 'Paid', CANCELLED: 'Cancelled' };

// Every payment recorded in the group, newest first. One that's recorded but not paid yet
// can be marked as paid here by the person who pays or receives it.
export default function PaymentsPage() {
  const { session, groupId, base, nameFor, myId } = useOutletContext();
  const onAuthError = useAuthRedirect();
  const [params, setParams] = useSearchParams();
  const pageIndex = Math.max(0, (Number.parseInt(params.get('page'), 10) || 1) - 1);

  const load = useCallback(
    () => getGroupSettlements(session.token, groupId, { page: pageIndex, size: PAGE_SIZE }),
    [session.token, groupId, pageIndex],
  );
  const { data: page, error, reload, setData } = useLoad(load);

  const [busyId, setBusyId] = useState(null);
  const [notice, setNotice] = useState('');
  const [actionError, setActionError] = useState('');

  async function markAsPaid(payment) {
    setBusyId(payment.settlementId);
    setNotice('');
    setActionError('');
    try {
      const updated = await markPaymentAsPaid(session.token, payment.settlementId);
      setData({
        ...page,
        content: page.content.map((p) => (p.settlementId === updated.settlementId ? updated : p)),
      });
      setNotice('Marked as paid.');
    } catch (err) {
      if (onAuthError(err)) return;
      setActionError(
        describeError(err, {
          400: "This payment can't be marked as paid. Reload the page to see its latest status.",
          403: 'Only the person paying or receiving this can mark it as paid.',
          404: "This payment doesn't exist any more, or you're no longer in this group.",
          409: 'This payment changed just now. Reload the page and try again.',
        }),
      );
    } finally {
      setBusyId(null);
    }
  }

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
            Payments marked as paid will appear here.
          </Empty>
        )
      ) : (
        <>
          <ul className="exp-cards">
            {page.content.map((payment) => {
              const mine = payment.paidBy === myId || payment.paidTo === myId;
              const payer = nameFor(payment.paidBy);
              const payee = nameFor(payment.paidTo);
              return (
                <li key={payment.settlementId} className={`exp-card exp-payment${mine ? ' exp-card--mine' : ''}`}>
                  <Avatar name={payer} />
                  <div className="exp-payment__body">
                    <p className="exp-payment__who">
                      {payer} paid {payee}
                    </p>
                    <p className="exp-payment__meta">
                      {formatDateTime(payment.createdAt)} ·{' '}
                      <span className={`exp-status exp-status--${payment.status.toLowerCase()}`}>
                        {STATUS_LABELS[payment.status] ?? payment.status}
                      </span>
                    </p>
                  </div>
                  <div className="exp-payment__side">
                    <span className="exp-amount">{formatMoney(payment.amount)}</span>
                    {mine && payment.status === 'PENDING' && (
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
