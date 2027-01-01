import { useCallback, useEffect, useMemo, useRef, useState } from 'react';
import { Outlet, useLocation, useNavigate, useParams } from 'react-router';
import { logout } from '../../api.js';
import { readSession } from '../../auth.js';
import { getChatSummaries, markGroupDelivered } from '../chat/api.js';
import { createChatSocket } from '../chat/chatSocket.js';
import {
  applyGroupMessageSummary,
  applyGroupReadSummary,
  clearGroupUnread,
  indexSummaries,
  unreadNotificationsForGroup,
} from '../chat/chatUtils.js';
import '../chat/chat.css';
import NotificationsPanel from '../notifications/NotificationsPanel.jsx';
import { useNotifications } from '../notifications/useNotifications.js';
import { getMyCircles } from './api.js';
import { CreateCircleDialog } from './components/CircleDialogs.jsx';
import Sidebar from './components/Sidebar.jsx';
import { describeError } from './errors.js';
import { lower } from './format.js';
import { useLoad, usePageVisible } from './hooks.js';
import './groups.css';

// The frame of concept A: the blue sidebar with your circles on the left, the open circle on the right.
// Also owns the single shared STOMP chat connection reused when switching between circles.
export default function GroupsLayout() {
  const navigate = useNavigate();
  const { pathname } = useLocation();
  const { groupId } = useParams();
  const onCallsPage = pathname.startsWith('/calls');
  const [session] = useState(readSession);
  const [createOpen, setCreateOpen] = useState(false);
  const [inviteOpen, setInviteOpen] = useState(false);
  const [notificationsOpen, setNotificationsOpen] = useState(false);
  const [chatStatus, setChatStatus] = useState('connecting');
  const [chatSocket, setChatSocket] = useState(null);
  const [summaries, setSummaries] = useState({});
  const socketRef = useRef(null);
  const activeGroupRef = useRef(groupId);
  activeGroupRef.current = groupId;
  const readChannelRef = useRef(null);

  const loadCircles = useCallback(() => getMyCircles(session.token), [session.token]);
  const circles = useLoad(loadCircles);
  const reloadCircles = circles.reload;

  const groupIdsKey = useMemo(
    () => (circles.data?.items ?? []).map((c) => lower(c.groupId)).sort().join(','),
    [circles.data?.items],
  );

  // The second tick: this device has the message, even though its chat isn't open.
  // The open chat reports its own messages (GroupChatPanel).
  const deliveredRef = useRef({});
  const reportDelivered = useCallback((targetGroupId, messageId) => {
    const key = lower(targetGroupId);
    const id = Number(messageId ?? 0);
    const before = deliveredRef.current[key] ?? 0;
    // Another tab may have logged in as someone else: don't report in their name
    if (id <= before || lower(readSession()?.userId) !== lower(session?.userId)) return;
    deliveredRef.current[key] = id;
    markGroupDelivered(targetGroupId, id).catch(() => {
      if (deliveredRef.current[key] === id) deliveredRef.current[key] = before;
    });
  }, [session?.userId]);

  const refreshSummaries = useCallback(async () => {
    const ids = groupIdsKey ? groupIdsKey.split(',').filter(Boolean) : [];
    if (ids.length === 0) {
      setSummaries({});
      return;
    }
    try {
      const list = await getChatSummaries(ids);
      const fresh = indexSummaries(list);
      // Keep anything read while this request was on its way
      setSummaries((prev) => Object.entries(fresh).reduce((next, [key, { groupId: id, lastReadMessageId }]) => {
        const readHere = prev[key]?.lastReadMessageId ?? 0;
        return readHere > lastReadMessageId
          ? applyGroupReadSummary(next, id, readHere, { myId: session?.userId })
          : next;
      }, fresh));
      for (const { groupId: id, lastMessage, unreadCount } of Object.values(fresh)) {
        if (unreadCount > 0) reportDelivered(id, lastMessage?.id);
      }
    } catch {
      // Non-fatal: will retry on next reconnect
    }
  }, [groupIdsKey, reportDelivered, session?.userId]);

  useEffect(() => {
    refreshSummaries();
  }, [refreshSummaries]);

  // Cross-tab instant read sync for the same user account.
  useEffect(() => {
    if (typeof BroadcastChannel === 'undefined') return undefined;
    const channel = new BroadcastChannel('circleup-chat-read');
    readChannelRef.current = channel;
    channel.onmessage = (event) => {
      const data = event?.data;
      if (!data?.groupId || lower(data.userId) !== lower(session?.userId)) return;
      setSummaries((prev) => applyGroupReadSummary(prev, data.groupId, data.lastReadMessageId, { myId: session?.userId }));
    };
    return () => {
      channel.close();
      readChannelRef.current = null;
    };
  }, [session?.userId]);

  const markSummaryRead = useCallback((targetGroupId, lastReadMessageId) => {
    if (!targetGroupId || !lastReadMessageId) return;
    setSummaries((prev) => applyGroupReadSummary(prev, targetGroupId, lastReadMessageId, { myId: session?.userId }));
    try {
      readChannelRef.current?.postMessage({
        userId: session?.userId,
        groupId: targetGroupId,
        lastReadMessageId: Number(lastReadMessageId),
      });
    } catch {
      // Ignore BroadcastChannel errors
    }
  }, [session?.userId]);

  // Single shared STOMP connection for group chat + live sidebar summaries across all circle switches.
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

  useEffect(() => {
    if (!chatSocket) return undefined;
    chatSocket.setSummaryListener((event) => {
      if (!event?.type) return;
      if (event.type === 'GROUP_MESSAGE_UPDATED') {
        setSummaries((prev) => applyGroupMessageSummary(prev, event, {
          myId: session?.userId,
          activeGroupId: activeGroupRef.current,
          pageVisible: document.visibilityState !== 'hidden',
        }));
        const fromMe = lower(event.senderId) === lower(session?.userId);
        if (!fromMe && lower(event.groupId) !== lower(activeGroupRef.current)) {
          reportDelivered(event.groupId, event.lastMessage?.id);
        }
      } else if (event.type === 'GROUP_READ_UPDATED') {
        setSummaries((prev) => applyGroupReadSummary(prev, event.groupId, event.lastReadMessageId, { myId: session?.userId }));
      }
    });
    return () => chatSocket.setSummaryListener(null);
  }, [chatSocket, session?.userId, reportDelivered]);

  // Opening a circle, or coming back to its tab, removes its badge straight away
  const pageVisible = usePageVisible();
  useEffect(() => {
    if (groupId && pageVisible) setSummaries((prev) => clearGroupUnread(prev, groupId));
  }, [groupId, pageVisible, summaries]);

  // Re-fetch authoritative unread counts & previews after STOMP reconnect.
  const prevChatStatusRef = useRef(chatStatus);
  useEffect(() => {
    if (prevChatStatusRef.current !== 'connected' && chatStatus === 'connected') {
      refreshSummaries();
    }
    prevChatStatusRef.current = chatStatus;
  }, [chatStatus, refreshSummaries]);

  const notifications = useNotifications(session.token, {
    onGroupChanged: reloadCircles,
    onAccessEnded: (endedGroupId) => {
      reloadCircles();
      if (lower(endedGroupId) === lower(groupId)) navigate('/dashboard', { replace: true });
    },
  });

  // Opening a circle also marks its notifications in the bell as read, and any that arrive while it's open.
  // Each is tried once per visit: a refused one turns unread again, which would otherwise repeat forever.
  const { items: noteItems, markGroupRead } = notifications;
  const triedNotes = useRef(new Set());
  useEffect(() => {
    triedNotes.current.clear();
  }, [groupId, pageVisible]);
  useEffect(() => {
    if (!groupId || !pageVisible) return;
    const ids = unreadNotificationsForGroup(noteItems, groupId)
      .map((note) => note.id)
      .filter((id) => !triedNotes.current.has(id));
    if (ids.length === 0) return;
    ids.forEach((id) => triedNotes.current.add(id));
    markGroupRead(groupId, ids);
  }, [groupId, pageVisible, noteItems, markGroupRead]);

  const logOut = useCallback(async () => {
    socketRef.current?.disconnect();
    await logout();
    navigate('/login', { replace: true });
  }, [navigate]);

  const opened = useCallback(
    (circle) => {
      setCreateOpen(false);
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
    inviteOpen,
    closeInvite: () => setInviteOpen(false),

    // Location / notification live updates
    subscribeGroup: notifications.subscribeGroup,
    liveStatus: notifications.status,

    // Chat live updates
    chatSocket,
    chatStatus,
    summaries,
    markSummaryRead,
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
    summaries,
    markSummaryRead,
    notifications,
  ],
);

  const noCircles = circles.data?.items?.length === 0;

  return (
    <div className={`circles${groupId ? ' circles--open' : ''}${onCallsPage ? ' circles--calls' : ''}${noCircles ? ' circles--empty' : ''}`}>
      <Sidebar
        session={session}
        circles={circles.data}
        error={circles.error ? describeError(circles.error) : ''}
        onRetry={circles.reload}
        selectedId={groupId}
        summaries={summaries}
        onCreate={() => setCreateOpen(true)}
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
    </div>
  );
}
