import { useCallback } from 'react';
import { Link, useOutletContext } from 'react-router';
import { getBalances } from '../api.js';
import { describeError, GROUP_GONE } from '../errors.js';
import { useLoad } from '../hooks.js';
import { formatMoney } from '../format.js';
import Avatar from '../components/Avatar.jsx';
import { PlusIcon } from '../components/Icons.jsx';
import { Empty, LoadError, Loading } from '../components/States.jsx';

// What each member paid, their share of the expenses, and where that leaves them.
// Only payments marked as paid count.
function standing(net, isMe) {
  const value = Number(net);
  if (value > 0) return `${isMe ? 'You get' : 'Gets'} back ${formatMoney(value)}`;
  if (value < 0) return `${isMe ? 'You owe' : 'Owes'} ${formatMoney(value)}`;
  return isMe ? "You're settled up" : 'Settled up';
}

export default function BalancesPage() {
  const { session, groupId, base, nameFor, myId } = useOutletContext();

  const load = useCallback(() => getBalances(session.token, groupId), [session.token, groupId]);
  const { data: balances, error, reload } = useLoad(load);

  // You first, then whoever is owed the most down to whoever owes the most
  const sorted = balances
    ? [...balances].sort((a, b) => (a.userId === myId ? -1 : b.userId === myId ? 1 : b.netBalance - a.netBalance))
    : [];
  const mine = sorted.find((b) => b.userId === myId);

  return (
    <section className="exp-section" aria-labelledby="balances-heading">
      <h2 id="balances-heading" className="exp-label">Balances</h2>

      {error ? (
        <LoadError message={describeError(error, { 404: GROUP_GONE }, "We couldn't load the balances.")} onRetry={reload} />
      ) : !balances ? (
        <Loading>Loading balances…</Loading>
      ) : balances.length === 0 ? (
        <Empty
          action={
            <Link className="button button--small" to={`${base}/new`}>
              <PlusIcon />
              Add expense
            </Link>
          }
        >
          Everyone's balance will appear here once the group adds an expense.
        </Empty>
      ) : (
        <>
          <p className="exp-summary">
            {mine ? standing(mine.netBalance, true) : "You're not in any expenses yet"}
          </p>
          <ul className="exp-cards">
            {sorted.map((balance) => {
              const isMe = balance.userId === myId;
              return (
                <li key={balance.userId} className={`exp-card exp-balance${isMe ? ' exp-card--mine' : ''}`}>
                  <Avatar name={nameFor(balance.userId)} />
                  <div className="exp-balance__body">
                    <p className="exp-balance__name">{nameFor(balance.userId)}</p>
                    <p className="exp-balance__meta">
                      Paid {formatMoney(balance.totalPaid)} · Share {formatMoney(balance.totalOwed)}
                    </p>
                  </div>
                  <p className="exp-balance__net">{standing(balance.netBalance, isMe)}</p>
                </li>
              );
            })}
          </ul>
        </>
      )}
    </section>
  );
}
