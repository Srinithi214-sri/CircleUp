import { useCallback } from 'react';
import { Link, useOutletContext, useSearchParams } from 'react-router';
import { getGroupExpenses } from '../api.js';
import { describeError, GROUP_GONE } from '../errors.js';
import { useLoad } from '../hooks.js';
import ExpenseRow from '../components/ExpenseRow.jsx';
import Pagination from '../components/Pagination.jsx';
import { PlusIcon } from '../components/Icons.jsx';
import { Empty, LoadError, Loading } from '../components/States.jsx';

const PAGE_SIZE = 20;

// Every expense in the group, 20 at a time. The page number is in the address (?page=2), so the
// back button and shared links keep it.
export default function ExpenseHistoryPage() {
  const { session, groupId, base, nameFor, myId } = useOutletContext();
  const [params, setParams] = useSearchParams();
  const pageIndex = Math.max(0, (Number.parseInt(params.get('page'), 10) || 1) - 1);

  const load = useCallback(
    () => getGroupExpenses(session.token, groupId, { page: pageIndex, size: PAGE_SIZE }),
    [session.token, groupId, pageIndex],
  );
  const { data: page, error, reload } = useLoad(load);

  const goTo = (index) => {
    setParams(index === 0 ? {} : { page: String(index + 1) });
    window.scrollTo({ top: 0 });
  };

  return (
    <section className="exp-section" aria-labelledby="history-heading">
      <div className="exp-section__top">
        <h2 id="history-heading" className="exp-label">All expenses</h2>
        {page && <p className="exp-count">{page.totalElements} in total</p>}
      </div>

      {error ? (
        <LoadError message={describeError(error, { 404: GROUP_GONE }, "We couldn't load the expenses.")} onRetry={reload} />
      ) : !page ? (
        <Loading>Loading expenses…</Loading>
      ) : page.content.length === 0 ? (
        pageIndex > 0 ? (
          <Empty action={<button type="button" className="button button--small" onClick={() => goTo(0)}>Go to the first page</button>}>
            There are no expenses on this page.
          </Empty>
        ) : (
          <Empty
            action={
              <Link className="button button--small" to={`${base}/new`}>
                <PlusIcon />
                Add expense
              </Link>
            }
          >
            Expenses the group adds will appear here.
          </Empty>
        )
      ) : (
        <>
          <ul className="exp-list">
            {page.content.map((expense) => (
              <ExpenseRow key={expense.expenseId} expense={expense} base={base} nameFor={nameFor} myId={myId} />
            ))}
          </ul>
          <Pagination page={page} onChange={goTo} label="Expense pages" />
        </>
      )}
    </section>
  );
}
