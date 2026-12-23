import { useCallback } from 'react';
import { useNavigate, useOutletContext, useParams } from 'react-router';
import { getExpense, updateExpense } from '../api.js';
import { describeError, EXPENSE_GONE } from '../errors.js';
import { useAuthRedirect, useLoad } from '../hooks.js';
import ExpenseForm from '../components/ExpenseForm.jsx';
import { LoadError, Loading } from '../components/States.jsx';

const twoDecimals = (value) => (value == null ? '' : Number(value).toFixed(2));

export default function EditExpensePage() {
  const { session, groupId, base, members, myId } = useOutletContext();
  const { expenseId } = useParams();
  const navigate = useNavigate();
  const onAuthError = useAuthRedirect();
  const detailsPath = `${base}/${expenseId}`;

  const load = useCallback(async () => {
    const expense = await getExpense(session.token, expenseId);
    if (expense.groupId !== groupId) throw Object.assign(new Error('other group'), { status: 404 });
    return expense;
  }, [session.token, expenseId, groupId]);
  const { data: expense, error, reload } = useLoad(load);

  if (error) {
    return <LoadError message={describeError(error, { 400: EXPENSE_GONE, 404: EXPENSE_GONE }, "We couldn't load this expense.")} onRetry={reload} />;
  }
  if (!expense) return <Loading>Loading the expense…</Loading>;

  const people = members.map((m) => ({ ...m, label: m.userId === myId ? `${m.name} (you)` : m.name }));
  const memberIds = new Set(people.map((m) => m.userId));
  // Only current members can be in the split; anyone who has left is dropped, and the form says so
  const shares = expense.shares.filter((s) => memberIds.has(s.userId));
  const leftCount = expense.shares.length - shares.length;

  const initial = {
    description: expense.description,
    amount: twoDecimals(expense.amount),
    expenseDate: expense.expenseDate ?? '',
    paidBy: memberIds.has(expense.paidBy) ? expense.paidBy : '',
    category: expense.category ?? '',
    note: expense.note ?? '',
    splitType: expense.splitType,
    participants: people.map((m) => m.userId).filter((id) => shares.some((s) => s.userId === id)),
    exact: Object.fromEntries(shares.map((s) => [s.userId, twoDecimals(s.amount)])),
    percent: Object.fromEntries(shares.map((s) => [s.userId, s.percentage == null ? '' : String(Number(s.percentage))])),
  };

  async function save(body) {
    try {
      await updateExpense(session.token, expenseId, body);
      navigate(detailsPath, { state: { notice: 'Changes saved.' } });
    } catch (err) {
      onAuthError(err);
      throw err;
    }
  }

  return (
    <section className="exp-section" aria-labelledby="edit-heading">
      <h2 id="edit-heading" className="exp-page-title">Edit expense</h2>
      {(leftCount > 0 || !initial.paidBy) && (
        <p className="banner banner--info" role="status">
          Someone in this expense has left the group, so they've been taken out of it. Check who paid and the split before saving.
        </p>
      )}
      <ExpenseForm
        initial={initial}
        members={people}
        groupId={groupId}
        submitLabel="Save changes"
        busyLabel="Saving changes…"
        cancelTo={detailsPath}
        onSave={save}
        describe={(err) =>
          describeError(err, {
            400: "Some details weren't accepted. Check the form and try again.",
            403: 'Only the person who added this expense, or the group owner, can edit it.',
            404: EXPENSE_GONE,
            409: 'Someone changed this expense while you were editing. Reload it and try again.',
          })
        }
      />
    </section>
  );
}
