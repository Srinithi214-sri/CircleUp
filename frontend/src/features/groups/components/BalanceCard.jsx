import { useCallback } from 'react';
import { Link } from 'react-router';
import { getDebts } from '../../expenses/api.js';
import { formatMoney, lower, namesIn } from '../format.js';
import { useLoad } from '../hooks.js';

// How many people the card names before it says "and N more"
const SHOWN = 3;

/**
 * Where you stand in this circle, pinned above the thread: the total you get back or owe,
 * and who it's with. Built from expense-service's simplified debts (the same list as
 * "Who owes whom"), so the total matches the Balances tab. Only payments marked as paid count.
 */
export default function BalanceCard({ token, circle, myId, base, hasExpenses }) {
  const load = useCallback(() => getDebts(token, circle.groupId), [token, circle.groupId]);
  const debts = useLoad(load);

  // Nothing to sum up until the circle has an expense, and no empty frame while it loads
  if (!hasExpenses || (!debts.data && !debts.error)) return null;

  if (debts.error) {
    return (
      <div className="balance-note" role="alert">
        Your balance in this circle couldn't be loaded.
        <button type="button" className="text-button" onClick={debts.reload}>Try again</button>
      </div>
    );
  }

  const nameFor = namesIn(circle.members, myId);
  // "You owe a former member", not "You owe A former member"
  const afterVerb = (userId) => nameFor(userId).replace(/^A former member$/, 'a former member');
  const owedToMe = debts.data.filter((d) => lower(d.creditorId) === myId);
  const iOwe = debts.data.filter((d) => lower(d.debtorId) === myId);
  const sum = (list) => list.reduce((total, d) => total + Number(d.amount), 0);
  // Rounded to paise, so adding up decimals never leaves a stray ₹0.00000001
  const net = Math.round((sum(owedToMe) - sum(iOwe)) * 100) / 100;

  if (net === 0) {
    return (
      <div className="balance-note">
        You're settled up in this circle.
        <Link className="text-button" to={`${base}/expenses/balances`}>See balances</Link>
      </div>
    );
  }

  const getsBack = net > 0;
  // The debts are simplified, so you're on one side only: everyone in the list pays you, or you pay them
  const lines = (getsBack ? owedToMe : iOwe).sort((a, b) => b.amount - a.amount);
  const hidden = lines.length - SHOWN;

  return (
    <section className="balance-card" aria-labelledby="balance-card-label">
      <div className="balance-card__top">
        <div>
          <p id="balance-card-label" className="balance-card__label">
            In this circle you {getsBack ? 'get back' : 'owe'}
          </p>
          <p className="balance-card__amount">{formatMoney(net)}</p>
        </div>
        {getsBack ? (
          <Link className="balance-card__action" to={`${base}/expenses/balances`}>See balances</Link>
        ) : (
          <Link className="balance-card__action" to={`${base}/expenses/settle`}>Settle up</Link>
        )}
      </div>

      <ul className="balance-card__lines">
        {lines.slice(0, SHOWN).map((debt) => (
          <li key={`${debt.debtorId}-${debt.creditorId}`} className="balance-card__line">
            <span>
              {getsBack ? `${nameFor(debt.debtorId)} owes you` : `You owe ${afterVerb(debt.creditorId)}`}
            </span>
            <span className="balance-card__line-amount">{formatMoney(debt.amount)}</span>
          </li>
        ))}
      </ul>
      {hidden > 0 && (
        <Link className="balance-card__more" to={`${base}/expenses/owes`}>
          and {hidden} more {hidden === 1 ? 'person' : 'people'}
        </Link>
      )}
    </section>
  );
}
