import { useNavigate, useOutletContext } from 'react-router';
import { createExpense } from '../api.js';
import { describeError, GROUP_GONE } from '../errors.js';
import { useAuthRedirect } from '../hooks.js';
import { today } from '../format.js';
import ExpenseForm from '../components/ExpenseForm.jsx';

export default function AddExpensePage() {
  const { session, groupId, base, members, myId } = useOutletContext();
  const navigate = useNavigate();
  const onAuthError = useAuthRedirect();

  const people = members.map((m) => ({ ...m, label: m.userId === myId ? `${m.name} (you)` : m.name }));
  const initial = {
    description: '',
    amount: '',
    expenseDate: today(),
    paidBy: people.some((m) => m.userId === myId) ? myId : (people[0]?.userId ?? ''),
    category: '',
    note: '',
    splitType: 'EQUAL',
    participants: people.map((m) => m.userId), // everyone in the group, until changed
    exact: {},
    percent: {},
  };

  async function save(body) {
    try {
      const created = await createExpense(session.token, body);
      navigate(`${base}/${created.expenseId}`, { state: { notice: 'Expense added.' } });
    } catch (error) {
      onAuthError(error);
      throw error;
    }
  }

  return (
    <section className="exp-section" aria-labelledby="add-heading">
      <h2 id="add-heading" className="exp-page-title">Add expense</h2>
      <ExpenseForm
        initial={initial}
        members={people}
        groupId={groupId}
        submitLabel="Add expense"
        busyLabel="Adding expense…"
        cancelTo={base}
        onSave={save}
        describe={(error) =>
          describeError(error, {
            400: "Some details weren't accepted. Check the form and try again.",
            403: "You can't add expenses to this group.",
            404: GROUP_GONE,
            409: 'Something changed in the group while you were saving. Check the details and try again.',
          })
        }
      />
    </section>
  );
}
