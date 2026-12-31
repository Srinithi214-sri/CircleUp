import { Link } from 'react-router';
import { formatDate, formatMoney } from '../format.js';

// One expense in a list: the whole row links to its details.
export default function ExpenseRow({ expense, base, nameFor, myId }) {
  const myShare = expense.shares?.find((share) => share.userId === myId);
  return (
    <li>
      <Link className="exp-row" to={`${base}/${expense.expenseId}`}>
        <span className="exp-row__date">{formatDate(expense.expenseDate)}</span>
        <span className="exp-row__body">
          <span className="exp-row__title">{expense.description}</span>
          <span className="exp-row__meta">
            Paid by {nameFor(expense.paidBy)}
            {myShare && <> · Your share {formatMoney(myShare.amount)}</>}
          </span>
        </span>
        <span className="exp-row__side">
          <span className="exp-amount">{formatMoney(expense.amount)}</span>
          {expense.category && <span className="exp-chip">{expense.category}</span>}
        </span>
      </Link>
    </li>
  );
}
