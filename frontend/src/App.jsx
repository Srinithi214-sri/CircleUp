import { lazy, Suspense } from 'react';
import { Navigate, Outlet, Route, Routes, useLocation, useParams } from 'react-router';
import { readSession, rememberDestination } from './auth.js';
import AuthLayout from './components/AuthLayout.jsx';
import LoginPage from './pages/LoginPage.jsx';
import RegisterPage from './pages/RegisterPage.jsx';
import IncomingCall from './features/calls/IncomingCall.jsx';
import CallHistoryPage from './features/calls/CallHistoryPage.jsx';
import ExpensesRoutes from './features/expenses/ExpensesRoutes.jsx';
import MediaRoutes from './features/media/MediaRoutes.jsx';
import GroupsLayout from './features/groups/GroupsLayout.jsx';
import NoCirclePage from './features/groups/pages/NoCirclePage.jsx';
import CircleRoute from './features/groups/pages/CirclePage.jsx';
import JoinPage from './features/groups/pages/JoinPage.jsx';
import InvitePage from './features/groups/pages/InvitePage.jsx';
import ModerationPage from './features/chat/pages/ModerationPage.jsx';

// Loaded only when someone opens a call: LiveKit is large
const CallPage = lazy(() => import('./features/calls/CallPage.jsx'));

// Logged-in users skip the login/register screens and open the unified Groups + Chat experience.
function GuestOnly() {
  return readSession() ? <Navigate to="/dashboard" replace /> : <Outlet />;
}

// Legacy /chat/:groupId links redirect into the unified group chat page.
function ChatGroupRedirect() {
  const { groupId } = useParams();
  return <Navigate to={`/groups/${groupId}`} replace />;
}

// Anyone without a valid token is sent to log in, and brought back to the page they wanted afterwards
// (for example an invite link, /join/K7QM3XPA9R).
function RequireSession() {
  const location = useLocation();
  if (readSession()) return <Outlet />;
  if (location.pathname !== '/dashboard' && location.pathname !== '/chat') {
    rememberDestination(location.pathname + location.search);
  }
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
        {/* Unified Groups + Chat experience: chat opens directly inside each group. */}
        <Route element={<IncomingCall />}>
          <Route element={<GroupsLayout />}>
            <Route path="/dashboard" element={<NoCirclePage />} />
            <Route path="/calls" element={<CallHistoryPage />} />
            <Route path="/groups/:groupId" element={<CircleRoute />} />
          </Route>
          <Route path="/groups/:groupId/expenses/*" element={<ExpensesRoutes />} />
          <Route path="/groups/:groupId/media/*" element={<MediaRoutes />} />
        </Route>
        <Route path="/chat" element={<Navigate to="/dashboard" replace />} />
        <Route path="/chat/:groupId" element={<ChatGroupRedirect />} />
        <Route path="/join/:code" element={<JoinPage />} />
        {/* A personal invite link from an email or a phone message */}
        <Route path="/invite/:token" element={<InvitePage />} />
        <Route path="/moderation" element={<ModerationPage />} />
        <Route path="/groups/:groupId/call" element={<Suspense fallback={null}><CallPage /></Suspense>} />
        <Route path="/calls/:callId" element={<Suspense fallback={null}><CallPage /></Suspense>} />
      </Route>
      <Route path="*" element={<Navigate to={readSession() ? '/dashboard' : '/login'} replace />} />
    </Routes>
  );
}
