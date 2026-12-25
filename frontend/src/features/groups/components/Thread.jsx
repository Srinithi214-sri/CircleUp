import { Link } from 'react-router';
import { dayKey, dayLabel, firstName, formatMoney, localDate, lower } from '../format.js';
import Avatar from './Avatar.jsx';

// expense-service sends createdAt without a time zone ("2026-12-23T21:43:06"). Its container runs on UTC,
// so it's read as UTC; it's only used to order things within a day.
function utc(localDateTime) {
  if (!localDateTime) return 0;
  return Date.parse(/[zZ]|[+-]\d\d:?\d\d$/.test(localDateTime) ? localDateTime : `${localDateTime}Z`) || 0;
}

/**
 * Everything that happened in the circle, oldest first, in days.
 * From group-service: who started the circle and when each member joined.
 * From expense-service: the latest expenses (their own date, the day the money was spent).
 * Events will join this list once event-service has a screen.
 */
export function buildThread(circle, expenses, myId) {
  const items = [];
  const byJoinTime = [...circle.members].sort((a, b) => Date.parse(a.joinedAt) - Date.parse(b.joinedAt));

  byJoinTime.forEach((member, index) => {
    const at = new Date(member.joinedAt);
    items.push({
      key: `joined-${member.userId}`,
      kind: index === 0 ? 'started' : 'joined',
      day: dayKey(at),
      time: at.getTime(),
      userId: lower(member.userId),
    });
  });

  for (const expense of expenses ?? []) {
    items.push({
      key: `expense-${expense.expenseId}`,
      kind: 'expense',
      day: expense.expenseDate ? dayKey(localDate(expense.expenseDate)) : dayKey(new Date(utc(expense.createdAt))),
      time: utc(expense.createdAt),
      expense,
      mine: lower(expense.paidBy) === myId,
    });
  }

  items.sort((a, b) => (a.day === b.day ? a.time - b.time : a.day < b.day ? -1 : 1));

  const days = [];
  for (const item of items) {
    if (days.at(-1)?.day !== item.day) days.push({ day: item.day, items: [] });
    days.at(-1).items.push(item);
  }
  return days;
}

function splitText(expense) {
  const shares = expense.shares ?? [];
  if (shares.length <= 1) return 'Not split with anyone';
  if (expense.splitType === 'EQUAL') return `Split ${shares.length} ways · ${formatMoney(shares[0].amount)} each`;
  return `Split between ${shares.length} people`;
}

// "Rahul joined" / "You joined", centred between the cards, as in the design
function SystemLine({ item, nameFor }) {
  const who = nameFor(item.userId);
  const text = item.kind === 'started' ? `${who} started the circle` : `${who} joined with the invite code`;
  return <li className="thread__system">{text}</li>;
}

function ExpenseCard({ item, base, nameFor, myId }) {
  const { expense, mine } = item;
  const myShare = expense.shares?.find((share) => lower(share.userId) === myId);
  const detailsLink = `${base}/expenses/${expense.expenseId}`;

  if (mine) {
    // Yours: on the right, filled blue
    return (
      <li className="thread__row thread__row--mine">
        <article className="bubble bubble--mine">
          <p className="bubble__lede">You paid</p>
          <div className="bubble__line">
            <Link className="bubble__title" to={detailsLink}>{expense.description}</Link>
            <p className="bubble__amount">{formatMoney(expense.amount)}</p>
          </div>
          <p className="bubble__meta">{splitText(expense)}</p>
        </article>
        <Avatar name={nameFor(myId, { full: true })} you size="small" />
      </li>
    );
  }

  const payer = nameFor(expense.paidBy, { full: true });
  return (
    <li className="thread__row">
      <Avatar name={payer} size="small" />
      <article className="bubble">
        <p className="bubble__lede"><strong>{nameFor(expense.paidBy)}</strong> paid</p>
        <div className="bubble__line">
          <Link className="bubble__title" to={detailsLink}>{expense.description}</Link>
          <p className="bubble__amount bubble__amount--blue">{formatMoney(expense.amount)}</p>
        </div>
        {myShare && Number(myShare.amount) > 0 ? (
          <div className="bubble__footer">
            <p>Your share <strong>{formatMoney(myShare.amount)}</strong></p>
            <Link className="pill-button" to={`${base}/expenses/settle`}>Settle up</Link>
          </div>
        ) : (
          <p className="bubble__meta">{splitText(expense)}</p>
        )}
      </article>
    </li>
  );
}

export default function Thread({ circle, expenses, myId, base }) {
  const names = new Map(circle.members.map((m) => [lower(m.userId), m.name || 'A member']));
  // In sentences: "You" for yourself, first names for others. For initials: the full name.
  const nameFor = (userId, { full = false } = {}) => {
    const id = lower(userId);
    const name = names.get(id);
    // Someone who left: group-service no longer knows their name. The empty name gives a "?" avatar.
    if (!name) return full ? '' : 'A former member';
    if (id === myId && !full) return 'You';
    return full ? name : firstName(name);
  };

  const days = buildThread(circle, expenses.data?.content, myId);
  const totalExpenses = expenses.data?.totalElements ?? 0;
  const shownExpenses = expenses.data?.content?.length ?? 0;

  return (
    <div className="thread">
      {totalExpenses > shownExpenses && (
        <p className="thread__note">
          Showing the {shownExpenses} latest expenses. <Link to={`${base}/expenses/history`}>See all {totalExpenses}</Link>
        </p>
      )}

      {days.map((day) => (
        <section key={day.day} className="thread__day" aria-labelledby={`day-${day.day}`}>
          <h3 id={`day-${day.day}`} className="thread__day-label">{dayLabel(day.day)}</h3>
          <ol className="thread__items">
            {day.items.map((item) =>
              item.kind === 'expense' ? (
                <ExpenseCard key={item.key} item={item} base={base} nameFor={nameFor} myId={myId} />
              ) : (
                <SystemLine key={item.key} item={item} nameFor={nameFor} />
              ),
            )}
          </ol>
        </section>
      ))}

      {expenses.error ? (
        <p className="thread__note" role="alert">
          Expenses can’t be shown right now. <button type="button" className="text-button" onClick={expenses.reload}>Try again</button>
        </p>
      ) : expenses.loading && !expenses.data ? (
        <p className="thread__note" role="status">Loading expenses…</p>
      ) : null}

      {/* Placeholder until event-service has a screen: clearly marked, nothing made up */}
      <div className="placeholder-card">
        <span className="soon-tag soon-tag--light">Coming soon</span>
        <p className="placeholder-card__title">Events</p>
        <p className="placeholder-card__text">Plans made in this circle, and who’s going, will show up here.</p>
      </div>
    </div>
  );
}
