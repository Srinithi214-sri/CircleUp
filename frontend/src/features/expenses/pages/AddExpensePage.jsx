import { useNavigate, useOutletContext, useSearchParams } from 'react-router';
import { postGroupActivity } from '../../chat/api.js';
import { createExpense } from '../api.js';
import { describeError, GROUP_GONE } from '../errors.js';
import { useAuthRedirect } from '../hooks.js';
import { today } from '../format.js';
import ExpenseForm from '../components/ExpenseForm.jsx';
import UpiQrManager from '../components/UpiQrManager.jsx';

export default function AddExpensePage() {
  const { session, groupId, base, members, myId } = useOutletContext();
  const navigate = useNavigate();
  const [searchParams] = useSearchParams();
  const onAuthError = useAuthRedirect();
  const fromChat = searchParams.get('from') === 'chat';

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
      const payer = people.find((m) => m.userId === String(created.paidBy ?? body.paidBy).toLowerCase());
      const paidByName = payer?.name || session.name || 'Member';
      // Publish structured activity card to group chat after Expense Service confirms save.
      try {
        await postGroupActivity(groupId, {
          type: 'EXPENSE_ACTIVITY',
          referenceId: created.expenseId,
          content: `${created.description}`,
          metadata: {
            title: created.description,
            amount: created.amount,
            paidById: created.paidBy,
            paidByName,
          },
        });
      } catch {
        // Non-fatal: expense is already persisted and notifications were triggered by expense-service.
      }
      if (fromChat) {
        navigate(`/groups/${groupId}`);
      } else {
        navigate(`${base}/${created.expenseId}`, { state: { notice: 'Expense added.' } });
      }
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
        cancelTo={fromChat ? `/groups/${groupId}` : base}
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

      {/* Separate from the form: your QR is managed on its own and never sent with the expense */}
      <UpiQrManager />
    </section>
  );
}
