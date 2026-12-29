import { useCallback, useEffect, useRef, useState, useSyncExternalStore } from 'react';
import { getEventPoll, submitRsvp } from '../../events/api.js';
import EventPollResponsesDialog from '../../events/EventPollResponsesDialog.jsx';
import PlanEventDialog from '../../events/PlanEventDialog.jsx';
import { describeError } from '../../groups/errors.js';
import { getGroupMessages, postGroupActivity } from '../api.js';
import { applyPollUpdate, mergeMessages, normalizeId, unreadChatNotificationsForGroup } from '../chatUtils.js';
import MessageInput from './MessageInput.jsx';
import MessageList from './MessageList.jsx';

const PAGE_SIZE = 50;

const STATUS_LABELS = {
  connected: 'Connected',
  connecting: 'Connecting…',
  reconnecting: 'Reconnecting…',
  offline: 'Offline',
  error: 'Connection issue',
};

function onVisibilityChange(callback) {
  document.addEventListener('visibilitychange', callback);
  return () => document.removeEventListener('visibilitychange', callback);
}

const isPageVisible = () => document.visibilityState !== 'hidden';

function eventIdOf(msg) {
  return msg?.poll?.eventId ?? (msg?.messageType === 'EVENT_ACTIVITY' ? msg.referenceId : null);
}

/**
 * Primary group chat panel embedded inside CirclePage (Screenshot 2),
 * reusing the single shared STOMP connection owned by GroupsLayout.
 */
export default function GroupChatPanel({
  groupId,
  members = [],
  session,
  chatSocket,
  connectionStatus,
  notifications,
  planEventOpen,
  onPlanEvent,
  onClosePlanEvent,
}) {
  const [messages, setMessages] = useState([]);
  const [paging, setPaging] = useState({ oldestId: null, hasMore: false });
  const [loading, setLoading] = useState(true);
  const [loadingOlder, setLoadingOlder] = useState(false);
  const [error, setError] = useState('');
  const [votingEventId, setVotingEventId] = useState(null);
  const [responsesEvent, setResponsesEvent] = useState(null); // { eventId, title }

  const messagesRef = useRef(messages);
  messagesRef.current = messages;
  const hydratedEventsRef = useRef(new Set());
  const myId = normalizeId(session.userId);

  // Mark unread CHAT notifications for this group read while viewing it, or on coming back to this tab.
  const pageVisible = useSyncExternalStore(onVisibilityChange, isPageVisible);
  useEffect(() => {
    if (!pageVisible || !groupId || !notifications?.items) return;
    const toRead = unreadChatNotificationsForGroup(notifications.items, groupId);
    for (const note of toRead) {
      notifications.markRead(note);
    }
  }, [pageVisible, groupId, notifications?.items, notifications?.markRead]);

  // Hydrate live RSVP counts & caller's vote from Event Service for event cards missing poll state.
  useEffect(() => {
    const missing = messages
      .filter((m) => {
        const eid = eventIdOf(m);
        if (!eid) return false;
        const key = normalizeId(eid);
        if (hydratedEventsRef.current.has(key)) return false;
        return !m.poll?.counts || m.poll?.myVote == null;
      })
      .map(eventIdOf);

    if (missing.length === 0) return undefined;
    let cancelled = false;
    for (const eid of missing) {
      const key = normalizeId(eid);
      hydratedEventsRef.current.add(key);
      getEventPoll(eid)
        .then((pollData) => {
          if (cancelled || !pollData) return;
          const all = [...(pollData.yes ?? []), ...(pollData.no ?? []), ...(pollData.maybe ?? [])];
          const mine = all.find((r) => normalizeId(r.userId) === myId);
          setMessages((prev) =>
            applyPollUpdate(prev, eid, {
              counts: pollData.summary,
              myVote: mine?.status ?? null,
            }),
          );
        })
        .catch(() => {
          hydratedEventsRef.current.delete(key);
        });
    }
    return () => {
      cancelled = true;
    };
  }, [messages, myId]);

  const reloadLatest = useCallback(async () => {
    try {
      const page = await getGroupMessages(groupId, { limit: PAGE_SIZE });
      const fetched = page?.messages ?? [];
      setMessages((prev) => mergeMessages(prev, fetched));
      setPaging({
        oldestId: page?.oldestId ?? null,
        hasMore: Boolean(page?.hasMore),
      });
      return fetched;
    } catch {
      return [];
    }
  }, [groupId]);

  const fetchMissed = useCallback(async () => {
    const existing = messagesRef.current;
    const lastId = existing.length > 0 ? existing[existing.length - 1].id : null;
    if (lastId == null) {
      await reloadLatest();
      return;
    }
    try {
      const page = await getGroupMessages(groupId, { afterId: lastId, limit: PAGE_SIZE });
      if (page?.messages?.length > 0) {
        setMessages((prev) => mergeMessages(prev, page.messages));
      }
    } catch {
      // Will retry on next reconnect
    }
  }, [groupId, reloadLatest]);

  // Load history & dynamically switch the shared STOMP socket subscription to this group.
  useEffect(() => {
    let cancelled = false;
    hydratedEventsRef.current.clear();
    setMessages([]);
    setPaging({ oldestId: null, hasMore: false });
    setError('');
    setLoading(true);

    getGroupMessages(groupId, { limit: PAGE_SIZE })
      .then((page) => {
        if (cancelled) return;
        setMessages((prev) => mergeMessages(prev, page?.messages ?? []));
        setPaging({
          oldestId: page?.oldestId ?? null,
          hasMore: Boolean(page?.hasMore),
        });
      })
      .catch((err) => {
        if (!cancelled) setError(describeError(err));
      })
      .finally(() => {
        if (!cancelled) setLoading(false);
      });

    chatSocket?.subscribeGroup(groupId, {
      onMessage: (payload) => {
        if (payload?.type === 'POLL_UPDATED' && payload.eventId) {
          setMessages((prev) => applyPollUpdate(prev, payload.eventId, payload));
          return;
        }
        if (payload?.id == null) return;
        setMessages((prev) => mergeMessages(prev, [payload]));
      },
      onError: (detail) => setError(detail),
    });

    return () => {
      cancelled = true;
    };
  }, [groupId, chatSocket]);

  const refreshAllPolls = useCallback(async () => {
    const eventIds = Array.from(new Set(messagesRef.current.map(eventIdOf).filter(Boolean)));
    for (const eid of eventIds) {
      try {
        const pollData = await getEventPoll(eid);
        if (!pollData) continue;
        const all = [...(pollData.yes ?? []), ...(pollData.no ?? []), ...(pollData.maybe ?? [])];
        const mine = all.find((r) => normalizeId(r.userId) === myId);
        setMessages((prev) =>
          applyPollUpdate(prev, eid, {
            counts: pollData.summary,
            myVote: mine?.status ?? null,
          }),
        );
      } catch {
        // Non-fatal: next update or reconnect will retry
      }
    }
  }, [myId]);

  // Refresh missed messages and live poll counts after reconnecting while this chat is open.
  const prevStatusRef = useRef(connectionStatus);
  useEffect(() => {
    if (prevStatusRef.current !== 'connected' && connectionStatus === 'connected' && messagesRef.current.length > 0) {
      fetchMissed();
      refreshAllPolls();
    }
    prevStatusRef.current = connectionStatus;
  }, [connectionStatus, fetchMissed, refreshAllPolls]);

  const handleLoadOlder = useCallback(async () => {
    if (paging.oldestId == null || loadingOlder) return;
    setLoadingOlder(true);
    try {
      const page = await getGroupMessages(groupId, { beforeId: paging.oldestId, limit: PAGE_SIZE });
      setMessages((prev) => mergeMessages(page?.messages ?? [], prev));
      setPaging({
        oldestId: page?.oldestId ?? paging.oldestId,
        hasMore: Boolean(page?.hasMore),
      });
    } catch (err) {
      setError(describeError(err));
    } finally {
      setLoadingOlder(false);
    }
  }, [groupId, paging.oldestId, loadingOlder]);

  const handleSend = useCallback(
    (content) => {
      if (!chatSocket) return false;
      try {
        setError('');
        chatSocket.sendMessage(groupId, content);
        return true;
      } catch (err) {
        setError(err?.message || 'Could not send message. Please check your connection.');
        return false;
      }
    },
    [chatSocket, groupId],
  );

  const handleVoteRsvp = useCallback(async (eventId, status) => {
    if (!eventId || !status) return;
    setError('');
    setVotingEventId(eventId);
    try {
      await submitRsvp(eventId, status);
      const pollData = await getEventPoll(eventId);
      setMessages((prev) =>
        applyPollUpdate(prev, eventId, {
          counts: pollData?.summary,
          myVote: status,
        }),
      );
    } catch (err) {
      setError(describeError(err, {
        403: 'Only group members can vote on this event.',
        409: 'This event is no longer open for RSVP.',
      }));
    } finally {
      setVotingEventId(null);
    }
  }, []);

  const handleEventCreated = useCallback(
    async (event) => {
      if (!event?.eventId) return;
      // Wait briefly for event-service's gRPC CreateEventPoll message so the canonical EVENT_POLL card appears.
      await new Promise((resolve) => setTimeout(resolve, 450));
      const latest = await reloadLatest();
      const target = normalizeId(event.eventId);
      const alreadyPresent =
        latest.some((m) => normalizeId(eventIdOf(m)) === target) ||
        messagesRef.current.some((m) => normalizeId(eventIdOf(m)) === target);
      if (alreadyPresent) return;

      // Fallback only if gRPC poll creation didn't arrive yet (chat-service deduplicates on eventId).
      try {
        const msg = await postGroupActivity(groupId, {
          type: 'EVENT_ACTIVITY',
          referenceId: event.eventId,
          content: event.title,
          metadata: {
            title: event.title,
            description: event.description || '',
            location: event.location,
            startDateTime: event.startDateTime,
            endDateTime: event.endDateTime,
          },
        });
        if (msg?.id != null) {
          setMessages((prev) => mergeMessages(prev, [msg]));
        }
      } catch {
        await reloadLatest();
      }
    },
    [groupId, reloadLatest],
  );

  const canSend = connectionStatus === 'connected';

  return (
    <section className="group-chat" aria-label="Group chat">
      <div className="group-chat__status-bar">
        <span className={`chat-status chat-status--${connectionStatus}`}>
          <span className="chat-status__dot" aria-hidden="true" />
          {STATUS_LABELS[connectionStatus] ?? connectionStatus}
        </span>
      </div>

      {error && (
        <div className="chat-banner" role="alert">
          <span>{error}</span>
          <button type="button" aria-label="Dismiss error" onClick={() => setError('')}>×</button>
        </div>
      )}

      <MessageList
        groupId={groupId}
        messages={messages}
        myId={myId}
        loading={loading}
        loadingOlder={loadingOlder}
        hasMore={paging.hasMore}
        votingEventId={votingEventId}
        onLoadOlder={handleLoadOlder}
        onVoteRsvp={handleVoteRsvp}
        onViewResponses={(eventId, title) => setResponsesEvent({ eventId, title })}
      />

      <MessageInput
        groupId={groupId}
        disabled={!canSend}
        onSend={handleSend}
        onPlanEvent={onPlanEvent}
      />

      <PlanEventDialog
        open={planEventOpen}
        onClose={onClosePlanEvent}
        groupId={groupId}
        onCreated={handleEventCreated}
      />

      <EventPollResponsesDialog
        open={Boolean(responsesEvent)}
        onClose={() => setResponsesEvent(null)}
        eventId={responsesEvent?.eventId}
        title={responsesEvent?.title}
        members={members}
        myId={myId}
      />
    </section>
  );
}
