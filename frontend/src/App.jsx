import { Navigate, Outlet, Route, Routes } from 'react-router';
import { readSession } from './auth.js';
import AuthLayout from './components/AuthLayout.jsx';
import LoginPage from './pages/LoginPage.jsx';
import RegisterPage from './pages/RegisterPage.jsx';
import DashboardPage from './pages/DashboardPage.jsx';
import ExpensesRoutes from './features/expenses/ExpensesRoutes.jsx';

// Logged-in users skip the login/register screens.
function GuestOnly() {
  return readSession() ? <Navigate to="/dashboard" replace /> : <Outlet />;
}

// Anyone without a valid token is sent to log in.
function RequireSession() {
  return readSession() ? <Outlet /> : <Navigate to="/login" replace />;
}

export default function App() {
  return (
    <Routes>
      <Route element={<GuestOnly />}>
        {/* One shared layout, so the photo panel stays put when switching between the two forms. */}
        <Route element={<AuthLayout />}>
          <Route path="/login" element={<LoginPage />} />
          <Route path="/register" element={<RegisterPage />} />
        </Route>
      </Route>
      <Route element={<RequireSession />}>
        <Route path="/dashboard" element={<DashboardPage />} />
        <Route path="/groups/:groupId/expenses/*" element={<ExpensesRoutes />} />
      </Route>
      <Route path="*" element={<Navigate to={readSession() ? '/dashboard' : '/login'} replace />} />
    </Routes>
  );
}
