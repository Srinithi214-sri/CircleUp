import { useCallback, useState } from 'react';
import { Link, useLocation, useNavigate, useOutletContext, useParams } from 'react-router';
import { deleteExpense, getExpense } from '../api.js';
import { describeError, EXPENSE_GONE } from '../errors.js';
import { useAuthRedirect, useLoad } from '../hooks.js';
import { formatDate, formatDateTime, formatMoney, SPLIT_LABELS } from '../format.js';
import Avatar from '../components/Avatar.jsx';
import { LoadError, Loading } from '../components/States.jsx';

export default function ExpenseDetailsPage() {
  const { session, groupId, base, nameFor, myId } = useOutletContext();
  const { expenseId } = useParams();
  const navigate = useNavigate();
  const notice = useLocation().state?.notice;
  const onAuthError = useAuthRedirect();

  const load = useCallback(async () => {
    const expense = await getExpense(session.token, expenseId);
    // The address names a group; an expense from another group is not shown under it
    if (expense.groupId !== groupId) throw Object.assign(new Error('other group'), { status: 404 });
    return expense;
  }, [session.token, expenseId, groupId]);
  const { data: expense, error, reload } = useLoad(load);

  const [confirming, setConfirming] = useState(false);
  const [deleting, setDeleting] = useState(false);
  const [actionError, setActionError] = useState('');

  async function remove() {
    setDeleting(true);
    setActionError('');
    try {
      await deleteExpense(session.token, expenseId);
      navigate(base, { state: { notice: 'Expense deleted.' } });
    } catch (err) {
      if (onAuthError(err)) return;
      setActionError(
        describeError(err, {
          403: 'Only the person who added this expense, or the group owner, can delete it.',
          404: EXPENSE_GONE,
          409: 'Someone changed this expense just now. Reload it and try again.',
        }),
      );
      setDeleting(false);
      setConfirming(false);
    }
  }

  if (error) {
    return (
      <section className="exp-section">
        <LoadError message={describeError(error, { 400: EXPENSE_GONE, 404: EXPENSE_GONE }, "We couldn't load this expense.")} onRetry={reload} />
        <Link className="exp-more" to={base}>Back to expenses</Link>
      </section>
    );
  }
  if (!expense) return <Loading>Loading the expense…</Loading>;

  return (
    <section className="exp-section" aria-labelledby="expense-heading">
      {notice && (
        <p className="banner banner--info" role="status">
          {notice}
        </p>
      )}

      <article className="exp-card exp-detail">
        <div className="exp-detail__top">
          <div>
            <h2 id="expense-heading" className="exp-page-title">{expense.description}</h2>
            <p className="exp-muted">{formatDate(expense.expenseDate)}</p>
          </div>
          <p className="exp-big-amount">{formatMoney(expense.amount)}</p>
        </div>

        <dl className="exp-facts">
          <div>
            <dt>Paid by</dt>
            <dd>{nameFor(expense.paidBy)}</dd>
          </div>
          <div>
            <dt>Split</dt>
            <dd>{SPLIT_LABELS[expense.splitType] ?? expense.splitType}</dd>
          </div>
          {expense.category && (
            <div>
              <dt>Category</dt>
              <dd>{expense.category}</dd>
            </div>
          )}
          {expense.createdAt && (
            <div>
              <dt>Added</dt>
              <dd>{formatDateTime(expense.createdAt)}</dd>
            </div>
          )}
        </dl>

        {expense.note && (
          <div>
            <h3 className="exp-label">Note</h3>
            <p className="exp-note">{expense.note}</p>
          </div>
        )}

        <div>
          <h3 className="exp-label">Shares</h3>
          <ul className="exp-shares">
            {expense.shares.map((share) => (
              <li key={share.userId} className={`exp-share${share.userId === myId ? ' is-mine' : ''}`}>
                <Avatar name={nameFor(share.userId)} size="small" />
                <span className="exp-share__name">{nameFor(share.userId)}</span>
                {share.percentage != null && expense.splitType === 'PERCENTAGE' && (
                  <span className="exp-muted">{Number(share.percentage)}%</span>
                )}
                <span className="exp-amount">{formatMoney(share.amount)}</span>
              </li>
            ))}
          </ul>
        </div>
      </article>

      {actionError && (
        <p className="banner banner--error" role="alert">
          {actionError}
        </p>
      )}

      {confirming ? (
        <div className="exp-confirm" role="group" aria-labelledby="delete-question">
          <p id="delete-question">Delete this expense? Everyone's balances will change, and this can't be undone.</p>
          <div className="exp-actions">
            <button type="button" className="button button--small" onClick={remove} disabled={deleting}>
              {deleting ? 'Deleting expense…' : 'Delete expense'}
            </button>
            <button type="button" className="button button--small exp-button-outline" onClick={() => setConfirming(false)} disabled={deleting}>
              Keep it
            </button>
          </div>
        </div>
      ) : (
        <div className="exp-actions">
          <Link className="button button--small" to={`${base}/${expense.expenseId}/edit`}>
            Edit expense
          </Link>
          <button type="button" className="button button--small exp-button-outline" onClick={() => setConfirming(true)}>
            Delete expense
          </button>
        </div>
      )}
    </section>
  );
}
