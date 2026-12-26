import { lazy, Suspense } from 'react';
import { Navigate, Outlet, Route, Routes, useLocation } from 'react-router';
import { readSession, rememberDestination } from './auth.js';
import AuthLayout from './components/AuthLayout.jsx';
import LoginPage from './pages/LoginPage.jsx';
import RegisterPage from './pages/RegisterPage.jsx';
import ExpensesRoutes from './features/expenses/ExpensesRoutes.jsx';
import GroupsLayout from './features/groups/GroupsLayout.jsx';
import NoCirclePage from './features/groups/pages/NoCirclePage.jsx';
import CircleRoute from './features/groups/pages/CirclePage.jsx';
import JoinPage from './features/groups/pages/JoinPage.jsx';
import InvitePage from './features/groups/pages/InvitePage.jsx';

// Loaded only when someone opens a call: LiveKit is large
const CallPage = lazy(() => import('./features/calls/CallPage.jsx'));

// Logged-in users skip the login/register screens.
function GuestOnly() {
  return readSession() ? <Navigate to="/dashboard" replace /> : <Outlet />;
}

// Anyone without a valid token is sent to log in, and brought back to the page they wanted afterwards
// (for example an invite link, /join/K7QM3XPA9R).
function RequireSession() {
  const location = useLocation();
  if (readSession()) return <Outlet />;
  if (location.pathname !== '/dashboard') rememberDestination(location.pathname + location.search);
  return <Navigate to="/login" replace />;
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
        {/* Circles (group-service): the sidebar stays put while you switch between circles */}
        <Route element={<GroupsLayout />}>
          <Route path="/dashboard" element={<NoCirclePage />} />
          <Route path="/groups/:groupId" element={<CircleRoute />} />
        </Route>
        <Route path="/join/:code" element={<JoinPage />} />
        {/* A personal invite link from an email or a phone message */}
        <Route path="/invite/:token" element={<InvitePage />} />
        <Route path="/groups/:groupId/call" element={<Suspense fallback={null}><CallPage /></Suspense>} />
        <Route path="/groups/:groupId/expenses/*" element={<ExpensesRoutes />} />
      </Route>
      <Route path="*" element={<Navigate to={readSession() ? '/dashboard' : '/login'} replace />} />
    </Routes>
  );
}
