import { useCallback, useEffect, useMemo, useRef, useState } from 'react';
import { useNavigate, useParams } from 'react-router';
import { logout } from '../../api.js';
import { readSession } from '../../auth.js';
import { getMyCircles } from '../groups/api.js';
import { CreateCircleDialog, JoinCircleDialog } from '../groups/components/CircleDialogs.jsx';
import { describeError } from '../groups/errors.js';
import NotificationsPanel from '../notifications/NotificationsPanel.jsx';
import { useNotifications } from '../notifications/useNotifications.js';
import '../groups/groups.css';
import './chat.css';
import { getChatSummaries, getGroupMessages, postGroupActivity } from './api.js';
import { createChatSocket } from './chatSocket.js';
import {
  applyPollUpdate,
  mergeMessages,
  normalizeId,
  unreadChatNotificationsForGroup,
  unreadCountByGroup,
} from './chatUtils.js';
import ChatWindow from './components/ChatWindow.jsx';
import GroupSidebar from './components/GroupSidebar.jsx';

const PAGE_SIZE = 50;

export default function ChatPage() {
  const navigate = useNavigate();
  const { groupId: routeGroupId } = useParams();
  const [session] = useState(readSession);

  const [circlesData, setCirclesData] = useState(null);
  const [circlesLoading, setCirclesLoading] = useState(true);
  const [circlesError, setCirclesError] = useState('');

  const [summariesByGroup, setSummariesByGroup] = useState({});
  const [messagesByGroup, setMessagesByGroup] = useState({});
  const [pagingByGroup, setPagingByGroup] = useState({});
  const [loadingGroupId, setLoadingGroupId] = useState(null);
  const [loadingOlder, setLoadingOlder] = useState(false);

  const [connectionStatus, setConnectionStatus] = useState('connecting');
  const [chatError, setChatError] = useState('');

  const [notificationsOpen, setNotificationsOpen] = useState(false);
  const [createOpen, setCreateOpen] = useState(false);
  const [joinOpen, setJoinOpen] = useState(false);

  const socketRef = useRef(null);
  const selectedIdRef = useRef(routeGroupId ?? null);
  const messagesByGroupRef = useRef(messagesByGroup);

  selectedIdRef.current = routeGroupId ?? null;
  messagesByGroupRef.current = messagesByGroup;

  const groups = circlesData?.items ?? [];
  const selectedGroup = useMemo(
    () => groups.find((g) => normalizeId(g.groupId) === normalizeId(routeGroupId)) ?? null,
    [groups, routeGroupId],
  );

  const loadSummaries = useCallback(async (items) => {
    const ids = (items ?? []).map((g) => g.groupId);
    if (ids.length === 0) return;
    try {
      const rows = await getChatSummaries(ids);
      setSummariesByGroup((prev) => {
        const next = { ...prev };
        for (const row of rows ?? []) {
          if (row?.groupId) next[normalizeId(row.groupId)] = row;
        }
        return next;
      });
    } catch {
      // Non-fatal: sidebar still renders group names and member counts
    }
  }, []);

  const loadCircles = useCallback(async () => {
    if (!session) return;
    setCirclesLoading(true);
    setCirclesError('');
    try {
      const data = await getMyCircles(session.token);
      setCirclesData(data);
      loadSummaries(data?.items ?? []);
    } catch (err) {
      if (err?.status === 401) {
        navigate('/login', { replace: true });
        return;
      }
      setCirclesError(describeError(err));
    } finally {
      setCirclesLoading(false);
    }
  }, [session, navigate, loadSummaries]);

  useEffect(() => {
    loadCircles();
  }, [loadCircles]);

  const notifications = useNotifications(session?.token, {
    onAccessEnded: (endedGroupId) => {
      loadCircles();
      if (normalizeId(endedGroupId) === normalizeId(selectedIdRef.current)) {
        navigate('/chat', { replace: true });
      }
    },
  });

  // Derive per-group unread chat counts directly from notification-service items.
  const unreadByGroup = useMemo(
    () => unreadCountByGroup(notifications.items),
    [notifications.items],
  );

  // When a CHAT notification arrives live for a group other than the open one, refresh previews.
  useEffect(() => {
    const items = notifications.items;
    if (!items || items.length === 0) return;
    const newest = items[0];
    if (newest?.type === 'CHAT' && normalizeId(newest.groupId) !== normalizeId(routeGroupId)) {
      loadSummaries(groups);
    }
  }, [notifications.items, routeGroupId, groups, loadSummaries]);

  // Mark unread CHAT notifications read when the user opens/views that group.
  useEffect(() => {
    if (!routeGroupId || !notifications.items) return;
    const toRead = unreadChatNotificationsForGroup(notifications.items, routeGroupId);
    for (const note of toRead) {
      notifications.markRead(note);
    }
  }, [routeGroupId, notifications.items, notifications.markRead]);

  const fetchMissedMessages = useCallback(async (groupId) => {
    const key = normalizeId(groupId);
    const existing = messagesByGroupRef.current[key] ?? [];
    const lastId = existing.length > 0 ? existing[existing.length - 1].id : null;
    if (lastId == null) return;
    try {
      const page = await getGroupMessages(groupId, { afterId: lastId, limit: PAGE_SIZE });
      if (page?.messages?.length > 0) {
        setMessagesByGroup((prev) => ({
          ...prev,
          [key]: mergeMessages(prev[key] ?? [], page.messages),
        }));
        const latest = page.messages[page.messages.length - 1];
        setSummariesByGroup((prev) => ({ ...prev, [key]: { groupId, lastMessage: latest } }));
      }
    } catch {
      // Will retry on next reconnect or manual reload
    }
  }, []);

  // Create ONE shared STOMP connection for the lifetime of ChatPage.
  useEffect(() => {
    if (!session) return undefined;
    const socket = createChatSocket({
      token: session.token,
      onStatus: setConnectionStatus,
      onReconnect: (groupId) => fetchMissedMessages(groupId),
      onError: (msg) => setChatError(msg),
    });
    socketRef.current = socket;

    return () => {
      socket.disconnect();
      socketRef.current = null;
    };
  }, [session, fetchMissedMessages]);

  // Load initial history & dynamically swap STOMP subscriptions when the selected group changes.
  useEffect(() => {
    const socket = socketRef.current;
    if (!routeGroupId) {
      socket?.unsubscribeGroup();
      return;
    }

    const key = normalizeId(routeGroupId);
    setChatError('');

    let cancelled = false;
    setLoadingGroupId(routeGroupId);
    getGroupMessages(routeGroupId, { limit: PAGE_SIZE })
      .then((page) => {
        if (cancelled) return;
        setMessagesByGroup((prev) => ({
          ...prev,
          [key]: mergeMessages(prev[key] ?? [], page?.messages ?? []),
        }));
        setPagingByGroup((prev) => ({
          ...prev,
          [key]: { oldestId: page?.oldestId ?? null, hasMore: Boolean(page?.hasMore) },
        }));
        if (page?.messages?.length > 0) {
          const latest = page.messages[page.messages.length - 1];
          setSummariesByGroup((prev) => ({ ...prev, [key]: { groupId: routeGroupId, lastMessage: latest } }));
        }
      })
      .catch((err) => {
        if (cancelled) return;
        if (err?.status === 401) {
          navigate('/login', { replace: true });
          return;
        }
        setChatError(describeError(err));
      })
      .finally(() => {
        if (!cancelled) setLoadingGroupId((cur) => (cur === routeGroupId ? null : cur));
      });

    socket?.subscribeGroup(routeGroupId, {
      onMessage: (payload) => {
        if (payload?.type === 'POLL_UPDATED' && payload.eventId && payload.poll) {
          setMessagesByGroup((prev) => ({
            ...prev,
            [key]: applyPollUpdate(prev[key] ?? [], payload.eventId, payload.poll),
          }));
          return;
        }
        if (payload?.id == null) return;
        setMessagesByGroup((prev) => ({
          ...prev,
          [key]: mergeMessages(prev[key] ?? [], [payload]),
        }));
        setSummariesByGroup((prev) => ({
          ...prev,
          [key]: { groupId: routeGroupId, lastMessage: payload },
        }));
      },
      onError: (detail) => setChatError(detail),
    });

    return () => {
      cancelled = true;
    };
  }, [routeGroupId, navigate]);

  const handleLoadOlder = useCallback(async () => {
    if (!routeGroupId) return;
    const key = normalizeId(routeGroupId);
    const oldestId = pagingByGroup[key]?.oldestId;
    if (oldestId == null || loadingOlder) return;
    setLoadingOlder(true);
    try {
      const page = await getGroupMessages(routeGroupId, { beforeId: oldestId, limit: PAGE_SIZE });
      setMessagesByGroup((prev) => ({
        ...prev,
        [key]: mergeMessages(page?.messages ?? [], prev[key] ?? []),
      }));
      setPagingByGroup((prev) => ({
        ...prev,
        [key]: { oldestId: page?.oldestId ?? oldestId, hasMore: Boolean(page?.hasMore) },
      }));
    } catch (err) {
      setChatError(describeError(err));
    } finally {
      setLoadingOlder(false);
    }
  }, [routeGroupId, pagingByGroup, loadingOlder]);

  const handleSend = useCallback(
    (content) => {
      if (!routeGroupId || !socketRef.current) return false;
      try {
        setChatError('');
        socketRef.current.sendMessage(routeGroupId, content);
        return true;
      } catch (err) {
        setChatError(err?.message || 'Could not send message. Please check your connection.');
        return false;
      }
    },
    [routeGroupId],
  );

  const handleEventCreated = useCallback(
    async (event) => {
      if (!routeGroupId || !event?.eventId) return;
      const key = normalizeId(routeGroupId);
      try {
        const msg = await postGroupActivity(routeGroupId, {
          type: 'EVENT_ACTIVITY',
          referenceId: event.eventId,
          content: event.title,
          metadata: {
            title: event.title,
            location: event.location,
            startDateTime: event.startDateTime,
            endDateTime: event.endDateTime,
          },
        });
        if (msg?.id != null) {
          setMessagesByGroup((prev) => ({
            ...prev,
            [key]: mergeMessages(prev[key] ?? [], [msg]),
          }));
          setSummariesByGroup((prev) => ({
            ...prev,
            [key]: { groupId: routeGroupId, lastMessage: msg },
          }));
        }
      } catch {
        // Non-fatal: event-service may have already published the EVENT_POLL over gRPC
      }
    },
    [routeGroupId],
  );

  const handleSelectGroup = useCallback(
    (groupId) => {
      navigate(`/chat/${groupId}`);
    },
    [navigate],
  );

  const handleLogOut = useCallback(async () => {
    socketRef.current?.disconnect();
    await logout();
    navigate('/login', { replace: true });
  }, [navigate]);

  const handleCreatedOrJoined = useCallback(
    (circle) => {
      setCreateOpen(false);
      setJoinOpen(false);
      loadCircles();
      navigate(`/chat/${circle.groupId}`);
    },
    [loadCircles, navigate],
  );

  const activeKey = routeGroupId ? normalizeId(routeGroupId) : null;
  const activeMessages = activeKey ? (messagesByGroup[activeKey] ?? []) : [];
  const activeHasMore = activeKey ? Boolean(pagingByGroup[activeKey]?.hasMore) : false;

  if (!session) return null;

  return (
    <div className={`chat-shell${routeGroupId ? ' chat-shell--open' : ''}`}>
      <GroupSidebar
        session={session}
        groups={groups}
        loading={circlesLoading}
        error={circlesError}
        onRetry={loadCircles}
        selectedGroupId={routeGroupId}
        summariesByGroup={summariesByGroup}
        unreadByGroup={unreadByGroup}
        totalUnreadNotifications={notifications.unread}
        onSelectGroup={handleSelectGroup}
        onCreateGroup={() => setCreateOpen(true)}
        onJoinGroup={() => setJoinOpen(true)}
        onOpenNotifications={() => {
          setNotificationsOpen(true);
          notifications.reload();
        }}
        onLogOut={handleLogOut}
      />

      <ChatWindow
        group={selectedGroup}
        myId={session.userId}
        messages={activeMessages}
        loadingMessages={loadingGroupId === routeGroupId}
        loadingOlder={loadingOlder}
        hasMore={activeHasMore}
        connectionStatus={connectionStatus}
        error={chatError}
        onDismissError={() => setChatError('')}
        onBack={() => navigate('/chat')}
        onLoadOlder={handleLoadOlder}
        onSend={handleSend}
        onEventCreated={handleEventCreated}
        onCreateGroup={() => setCreateOpen(true)}
      />

      <NotificationsPanel
        open={notificationsOpen}
        onClose={() => setNotificationsOpen(false)}
        token={session.token}
        notifications={notifications}
        circles={circlesData}
      />

      <CreateCircleDialog
        open={createOpen}
        onClose={() => setCreateOpen(false)}
        token={session.token}
        onCreated={handleCreatedOrJoined}
      />
      <JoinCircleDialog
        open={joinOpen}
        onClose={() => setJoinOpen(false)}
        token={session.token}
        onJoined={handleCreatedOrJoined}
      />
    </div>
  );
}
