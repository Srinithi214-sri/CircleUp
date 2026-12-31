import { Link, Route, Routes, useOutletContext } from 'react-router';
import ExpensesLayout from './components/ExpensesLayout.jsx';
import ExpenseListPage from './pages/ExpenseListPage.jsx';
import ExpenseHistoryPage from './pages/ExpenseHistoryPage.jsx';
import AddExpensePage from './pages/AddExpensePage.jsx';
import ExpenseDetailsPage from './pages/ExpenseDetailsPage.jsx';
import EditExpensePage from './pages/EditExpensePage.jsx';
import BalancesPage from './pages/BalancesPage.jsx';
import WhoOwesWhomPage from './pages/WhoOwesWhomPage.jsx';
import SettleUpPage from './pages/SettleUpPage.jsx';
import PaymentsPage from './pages/PaymentsPage.jsx';
import { Empty } from './components/States.jsx';
import './expenses.css';

function NotFound() {
  const { base } = useOutletContext();
  return (
    <Empty action={<Link className="button button--small" to={base}>Go to expenses</Link>}>
      There's nothing at this address.
    </Empty>
  );
}

// Everything under /groups/:groupId/expenses. App.jsx mounts this at /groups/:groupId/expenses/*.
export default function ExpensesRoutes() {
  return (
    <Routes>
      <Route element={<ExpensesLayout />}>
        <Route index element={<ExpenseListPage />} />
        <Route path="new" element={<AddExpensePage />} />
        <Route path="history" element={<ExpenseHistoryPage />} />
        <Route path="balances" element={<BalancesPage />} />
        <Route path="owes" element={<WhoOwesWhomPage />} />
        <Route path="settle" element={<SettleUpPage />} />
        <Route path="payments" element={<PaymentsPage />} />
        <Route path=":expenseId" element={<ExpenseDetailsPage />} />
        <Route path=":expenseId/edit" element={<EditExpensePage />} />
        <Route path="*" element={<NotFound />} />
      </Route>
    </Routes>
  );
}
