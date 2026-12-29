import { useCallback, useEffect, useMemo, useRef, useState } from 'react';
import { Outlet, useNavigate, useParams } from 'react-router';
import { logout } from '../../api.js';
import { readSession } from '../../auth.js';
import { createChatSocket } from '../chat/chatSocket.js';
import '../chat/chat.css';
import NotificationsPanel from '../notifications/NotificationsPanel.jsx';
import { useNotifications } from '../notifications/useNotifications.js';
import { getMyCircles } from './api.js';
import { CreateCircleDialog, JoinCircleDialog } from './components/CircleDialogs.jsx';
import Sidebar from './components/Sidebar.jsx';
import { describeError } from './errors.js';
import { lower } from './format.js';
import { useLoad } from './hooks.js';
import './groups.css';

// The frame of concept A: the blue sidebar with your circles on the left, the open circle on the right.
// Also owns the single shared STOMP chat connection reused when switching between circles.
export default function GroupsLayout() {
  const navigate = useNavigate();
  const { groupId } = useParams();
  const [session] = useState(readSession);
  const [createOpen, setCreateOpen] = useState(false);
  const [joinOpen, setJoinOpen] = useState(false);
  const [inviteOpen, setInviteOpen] = useState(false);
  const [notificationsOpen, setNotificationsOpen] = useState(false);
  const [chatStatus, setChatStatus] = useState('connecting');
  const [chatSocket, setChatSocket] = useState(null);
  const socketRef = useRef(null);

  const loadCircles = useCallback(() => getMyCircles(session.token), [session.token]);
  const circles = useLoad(loadCircles);
  const reloadCircles = circles.reload;

  // Single shared STOMP connection for group chat across all circle switches.
  useEffect(() => {
    if (!session) return undefined;
    const socket = createChatSocket({
      token: session.token,
      onStatus: setChatStatus,
    });
    socketRef.current = socket;
    setChatSocket(socket);
    return () => {
      socket.disconnect();
      socketRef.current = null;
      setChatSocket(null);
    };
  }, [session]);

  const notifications = useNotifications(session.token, {
    onGroupChanged: reloadCircles,
    onAccessEnded: (endedGroupId) => {
      reloadCircles();
      if (lower(endedGroupId) === lower(groupId)) navigate('/dashboard', { replace: true });
    },
  });

  const logOut = useCallback(async () => {
    socketRef.current?.disconnect();
    await logout();
    navigate('/login', { replace: true });
  }, [navigate]);

  const opened = useCallback(
    (circle) => {
      setCreateOpen(false);
      setJoinOpen(false);
      circles.reload();
      navigate(`/groups/${circle.groupId}`);
    },
    [circles, navigate],
  );

 const context = useMemo(
  () => ({
    session,
    myId: lower(session.userId),
    circles: circles.data,
    reloadCircles: circles.reload,
    openCreate: () => setCreateOpen(true),
    openJoin: () => setJoinOpen(true),
    inviteOpen,
    closeInvite: () => setInviteOpen(false),

    // Location / notification live updates
    subscribeGroup: notifications.subscribeGroup,
    liveStatus: notifications.status,

    // Chat live updates
    chatSocket,
    chatStatus,
    notifications,
  }),
  [
    session,
    circles.data,
    circles.reload,
    inviteOpen,
    notifications.subscribeGroup,
    notifications.status,
    chatSocket,
    chatStatus,
    notifications,
  ],
);

  const noCircles = circles.data?.items?.length === 0;

  return (
    <div className={`circles${groupId ? ' circles--open' : ''}${noCircles ? ' circles--empty' : ''}`}>
      <Sidebar
        session={session}
        circles={circles.data}
        error={circles.error ? describeError(circles.error) : ''}
        onRetry={circles.reload}
        selectedId={groupId}
        onCreate={() => setCreateOpen(true)}
        onJoin={() => setJoinOpen(true)}
        onInvite={() => setInviteOpen(true)}
        onLogOut={logOut}
        unread={notifications.unread}
        onNotifications={() => {
          setNotificationsOpen(true);
          notifications.reload();
        }}
      />
      <Outlet context={context} />

      <NotificationsPanel
        open={notificationsOpen}
        onClose={() => setNotificationsOpen(false)}
        token={session.token}
        notifications={notifications}
        circles={circles.data}
      />

      <CreateCircleDialog open={createOpen} onClose={() => setCreateOpen(false)} token={session.token} onCreated={opened} />
      <JoinCircleDialog open={joinOpen} onClose={() => setJoinOpen(false)} token={session.token} onJoined={opened} />
    </div>
  );
}
