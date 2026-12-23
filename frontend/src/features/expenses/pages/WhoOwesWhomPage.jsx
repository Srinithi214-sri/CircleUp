import { useCallback } from 'react';
import { Link, useOutletContext } from 'react-router';
import { getDebts } from '../api.js';
import { describeError, GROUP_GONE } from '../errors.js';
import { useLoad } from '../hooks.js';
import { formatMoney } from '../format.js';
import Avatar from '../components/Avatar.jsx';
import { ArrowRightIcon, PlusIcon } from '../components/Icons.jsx';
import { Empty, LoadError, Loading } from '../components/States.jsx';

// Who owes whom, from your point of view first. Comes from the same list as "Settle up"
// (GET /api/expenses/group/{id}/debts), grouped by whether it involves you.
function DebtList({ debts, nameFor }) {
  return (
    <ul className="exp-cards">
      {debts.map((debt) => (
        <li key={`${debt.debtorId}-${debt.creditorId}`} className="exp-card exp-debt">
          <span className="exp-debt__people">
            <Avatar name={nameFor(debt.debtorId)} size="small" />
            <span>{nameFor(debt.debtorId)}</span>
            <ArrowRightIcon className="exp-debt__arrow" />
            <span className="exp-visually-hidden">{nameFor(debt.debtorId) === 'You' ? 'owe' : 'owes'}</span>
            <Avatar name={nameFor(debt.creditorId)} size="small" />
            <span>{nameFor(debt.creditorId)}</span>
          </span>
          <span className="exp-amount">{formatMoney(debt.amount)}</span>
        </li>
      ))}
    </ul>
  );
}

export default function WhoOwesWhomPage() {
  const { session, groupId, base, nameFor, myId } = useOutletContext();

  const load = useCallback(() => getDebts(session.token, groupId), [session.token, groupId]);
  const { data: debts, error, reload } = useLoad(load);

  const iOwe = debts?.filter((d) => d.debtorId === myId) ?? [];
  const owedToMe = debts?.filter((d) => d.creditorId === myId) ?? [];
  const others = debts?.filter((d) => d.debtorId !== myId && d.creditorId !== myId) ?? [];
  const sum = (list) => list.reduce((total, d) => total + Number(d.amount), 0);

  return (
    <section className="exp-section" aria-labelledby="owes-heading">
      <h2 id="owes-heading" className="exp-label">Who owes whom</h2>

      {error ? (
        <LoadError message={describeError(error, { 404: GROUP_GONE }, "We couldn't work out who owes whom.")} onRetry={reload} />
      ) : !debts ? (
        <Loading>Working out who owes whom…</Loading>
      ) : debts.length === 0 ? (
        <Empty
          action={
            <Link className="button button--small" to={`${base}/new`}>
              <PlusIcon />
              Add expense
            </Link>
          }
        >
          Nobody owes anybody. Debts will appear here after someone adds an expense.
        </Empty>
      ) : (
        <div className="exp-groups">
          <div>
            <h3 className="exp-subheading">You owe {iOwe.length > 0 && <span className="exp-amount">{formatMoney(sum(iOwe))}</span>}</h3>
            {iOwe.length ? <DebtList debts={iOwe} nameFor={nameFor} /> : <p className="exp-muted">You don't owe anyone.</p>}
          </div>
          <div>
            <h3 className="exp-subheading">You're owed {owedToMe.length > 0 && <span className="exp-amount">{formatMoney(sum(owedToMe))}</span>}</h3>
            {owedToMe.length ? <DebtList debts={owedToMe} nameFor={nameFor} /> : <p className="exp-muted">Nobody owes you.</p>}
          </div>
          {others.length > 0 && (
            <div>
              <h3 className="exp-subheading">Between others</h3>
              <DebtList debts={others} nameFor={nameFor} />
            </div>
          )}
          <Link className="exp-more" to={`${base}/settle`}>Settle up</Link>
        </div>
      )}
    </section>
  );
}
