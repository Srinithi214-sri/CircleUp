import { useCallback, useMemo, useState } from 'react';
import { Outlet, useNavigate, useParams } from 'react-router';
import { clearToken, readSession } from '../../auth.js';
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
// It loads your list of circles once and hands it (and ways to change it) to the page on the right.
// On a narrow screen only one side shows at a time: the list, or the open circle with a back link.
export default function GroupsLayout() {
  const navigate = useNavigate();
  const { groupId } = useParams();
  const [session] = useState(readSession);
  const [createOpen, setCreateOpen] = useState(false);
  const [joinOpen, setJoinOpen] = useState(false);
  const [inviteOpen, setInviteOpen] = useState(false);

  const [notificationsOpen, setNotificationsOpen] = useState(false);

  const loadCircles = useCallback(() => getMyCircles(session.token), [session.token]);
  const circles = useLoad(loadCircles);
  const reloadCircles = circles.reload;

  // The bell, kept live over the WebSocket. When someone removes you from a circle, the list updates
  // and, if that circle is open, you're taken out of it.
  const notifications = useNotifications(session.token, {
    onAccessEnded: (endedGroupId) => {
      reloadCircles();
      if (lower(endedGroupId) === lower(groupId)) navigate('/dashboard', { replace: true });
    },
  });

  const logOut = useCallback(() => {
    clearToken();
    navigate('/login', { replace: true });
  }, [navigate]);

  // After creating or joining: show the new circle straight away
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
      // Live updates for one circle over the bell's connection: subscribeGroup(groupId, onMessage)
      // returns the function that stops them. liveStatus is "live" or "offline" (reload after a drop).
      subscribeGroup: notifications.subscribeGroup,
      liveStatus: notifications.status,
    }),
    [session, circles.data, circles.reload, inviteOpen, notifications.subscribeGroup, notifications.status],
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
          notifications.reload(); // anything a lost push missed
        }}
      />
      <Outlet context={context} />

      <NotificationsPanel
        open={notificationsOpen}
        onClose={() => setNotificationsOpen(false)}
        notifications={notifications}
        circles={circles.data}
      />

      <CreateCircleDialog open={createOpen} onClose={() => setCreateOpen(false)} token={session.token} onCreated={opened} />
      <JoinCircleDialog open={joinOpen} onClose={() => setJoinOpen(false)} token={session.token} onJoined={opened} />
    </div>
  );
}
