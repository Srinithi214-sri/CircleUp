import { useCallback } from 'react';
import { Link, useLocation, useOutletContext } from 'react-router';
import { getGroupExpenses } from '../api.js';
import { describeError, GROUP_GONE } from '../errors.js';
import { useLoad } from '../hooks.js';
import ExpenseRow from '../components/ExpenseRow.jsx';
import { PlusIcon } from '../components/Icons.jsx';
import { Empty, LoadError, Loading } from '../components/States.jsx';

const RECENT = 10;

// The group's latest expenses, with a way to add one and to see them all
export default function ExpenseListPage() {
  const { session, groupId, base, nameFor, myId } = useOutletContext();
  const notice = useLocation().state?.notice;

  const load = useCallback(
    () => getGroupExpenses(session.token, groupId, { page: 0, size: RECENT }),
    [session.token, groupId],
  );
  const { data: page, error, reload } = useLoad(load);

  const addButton = (
    <Link className="button button--small" to={`${base}/new`}>
      <PlusIcon />
      Add expense
    </Link>
  );

  return (
    <section className="exp-section" aria-labelledby="expenses-heading">
      <div className="exp-section__top">
        <h2 id="expenses-heading" className="exp-label">Latest expenses</h2>
        {page?.content.length > 0 && addButton}
      </div>

      {notice && (
        <p className="banner banner--info" role="status">
          {notice}
        </p>
      )}

      {error ? (
        <LoadError message={describeError(error, { 404: GROUP_GONE }, "We couldn't load the expenses.")} onRetry={reload} />
      ) : !page ? (
        <Loading>Loading expenses…</Loading>
      ) : page.content.length === 0 ? (
        <Empty action={addButton}>Expenses the group adds will appear here.</Empty>
      ) : (
        <>
          <ul className="exp-list">
            {page.content.map((expense) => (
              <ExpenseRow key={expense.expenseId} expense={expense} base={base} nameFor={nameFor} myId={myId} />
            ))}
          </ul>
          {page.totalElements > RECENT && (
            <Link className="exp-more" to={`${base}/history`}>
              See all {page.totalElements} expenses
            </Link>
          )}
        </>
      )}
    </section>
  );
}
