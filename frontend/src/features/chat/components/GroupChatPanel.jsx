import { useCallback, useEffect, useRef, useState, useSyncExternalStore } from 'react';
import { Link, useNavigate } from 'react-router';
import { readSession } from '../../../auth.js';
import { computeCallAvailableAt, applyLiveCallEvent, indexActiveCallsByEvent } from '../../calls/activeCalls.js';
import { getActiveCalls, startEventCall } from '../../calls/api.js';
import { getEvent, getEventPoll, submitRsvp } from '../../events/api.js';
import EventPollResponsesDialog from '../../events/EventPollResponsesDialog.jsx';
import PlanEventDialog from '../../events/PlanEventDialog.jsx';
import { describeError } from '../../groups/errors.js';
import {
  deleteGroupMessage,
  editGroupMessage,
  getGroupMessages,
  getGroupReadReceipts,
  markGroupDelivered,
  markGroupRead,
  postGroupActivity,
} from '../api.js';
import {
  applyAck,
  applyMessageDelete,
  applyMessageEdit,
  applyPollUpdate,
  applyReceiptUpdate,
  formatTypingText,
  latestOtherMessageId,
  mergeMessages,
  normalizeId,
  unreadChatNotificationsForGroup,
} from '../chatUtils.js';
import ChatSearchBar from './ChatSearchBar.jsx';
import MessageInput from './MessageInput.jsx';
import MessageList from './MessageList.jsx';
import ReportMessageDialog from './ReportMessageDialog.jsx';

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

function makeClientMessageId() {
  if (globalThis.crypto?.randomUUID) return globalThis.crypto.randomUUID();
  return `cm-${Date.now()}-${Math.random().toString(36).slice(2, 10)}`;
}

export default function GroupChatPanel({
  groupId,
  members = [],
  session,
  chatSocket,
  connectionStatus,
  subscribeGroup,
  liveStatus,
  onGroupRead,
  notifications,
  planEventOpen,
  onPlanEvent,
  onClosePlanEvent,
}) {
  const navigate = useNavigate();
  const [messages, setMessages] = useState([]);
  const [receipts, setReceipts] = useState([]);
  const [typers, setTypers] = useState({}); // { userId: { displayName, expiresAtMs } }
  const [paging, setPaging] = useState({ oldestId: null, hasMore: false });
  const [loading, setLoading] = useState(true);
  const [loadingOlder, setLoadingOlder] = useState(false);
  const [error, setError] = useState('');
  const [notice, setNotice] = useState('');
  const [searchOpen, setSearchOpen] = useState(false);
  const [replyTo, setReplyTo] = useState(null);
  const [editingMessage, setEditingMessage] = useState(null);
  const [reportMessage, setReportMessage] = useState(null);
  const [votingEventId, setVotingEventId] = useState(null);
  const [editingEventId, setEditingEventId] = useState(null);
  const [responsesEvent, setResponsesEvent] = useState(null);
  const [activeCallsByEvent, setActiveCallsByEvent] = useState({});
  const [eventMetaById, setEventMetaById] = useState({});
  const [nowMs, setNowMs] = useState(() => Date.now());

  const messagesRef = useRef(messages);
  messagesRef.current = messages;
  const hydratedEventsRef = useRef(new Set());
  const hydratedMetaRef = useRef(new Set());
  const lastDeliveredRef = useRef(0);
  const lastReadRef = useRef(0);
  const inFlightDeliveredRef = useRef(0);
  const inFlightReadRef = useRef(0);
  const myId = normalizeId(session.userId);
  const isAdmin = String(session?.role || '').toUpperCase() === 'ADMIN';
  const [accountConflict, setAccountConflict] = useState(false);

  // Detect if another tab in the same browser profile overwrote localStorage with a different user's JWT.
  useEffect(() => {
    const checkTokenOwner = () => {
      const current = readSession();
      setAccountConflict(Boolean(current?.userId && normalizeId(current.userId) !== myId));
    };
    checkTokenOwner();
    window.addEventListener('storage', checkTokenOwner);
    return () => window.removeEventListener('storage', checkTokenOwner);
  }, [myId]);

  const pageVisible = useSyncExternalStore(onVisibilityChange, isPageVisible);
  const pageVisibleRef = useRef(pageVisible);
  pageVisibleRef.current = pageVisible;

  // Periodically clear expired typing indicators.
  useEffect(() => {
    const timer = setInterval(() => {
      const now = Date.now();
      setTypers((prev) => {
        const next = {};
        let changed = false;
        for (const [uid, entry] of Object.entries(prev)) {
          if (entry.expiresAtMs > now) next[uid] = entry;
          else changed = true;
        }
        return changed ? next : prev;
      });
    }, 1000);
    return () => clearInterval(timer);
  }, []);

  // Stable callback: uses pageVisibleRef so switching tabs NEVER re-runs the group-load effect.
  // Also refuses to submit receipts if localStorage was switched to another user in another tab.
  const reportReceiptsFor = useCallback((candidateId) => {
    const idNum = Number(candidateId || 0);
    if (!idNum || !groupId) return;
    const active = readSession();
    if (active?.userId && normalizeId(active.userId) !== myId) {
      setAccountConflict(true);
      return;
    }
    const targetGroup = groupId;
    if (idNum > lastDeliveredRef.current && idNum > inFlightDeliveredRef.current) {
      inFlightDeliveredRef.current = idNum;
      markGroupDelivered(targetGroup, idNum)
        .then((saved) => {
          lastDeliveredRef.current = Math.max(lastDeliveredRef.current, Number(saved?.lastDeliveredMessageId ?? idNum));
        })
        .catch(() => {})
        .finally(() => {
          if (inFlightDeliveredRef.current === idNum) inFlightDeliveredRef.current = 0;
        });
    }
    if (pageVisibleRef.current && idNum > lastReadRef.current && idNum > inFlightReadRef.current) {
      inFlightReadRef.current = idNum;
      markGroupRead(targetGroup, idNum)
        .then((saved) => {
          const readId = Math.max(lastReadRef.current, Number(saved?.lastReadMessageId ?? idNum));
          lastReadRef.current = readId;
          lastDeliveredRef.current = Math.max(lastDeliveredRef.current, Number(saved?.lastDeliveredMessageId ?? idNum));
          onGroupRead?.(targetGroup, readId);
        })
        .catch(() => {})
        .finally(() => {
          if (inFlightReadRef.current === idNum) inFlightReadRef.current = 0;
        });
    }
  }, [groupId, myId, onGroupRead]);

  // Mark unread CHAT notifications & read watermark when returning to this tab.
  useEffect(() => {
    if (!pageVisible || !groupId) return;
    if (notifications?.items) {
      for (const note of unreadChatNotificationsForGroup(notifications.items, groupId)) {
        notifications.markRead(note);
      }
    }
    const latestOther = latestOtherMessageId(messagesRef.current, myId);
    if (latestOther != null) {
      reportReceiptsFor(latestOther);
    }
  }, [pageVisible, groupId, myId, notifications?.items, notifications?.markRead, reportReceiptsFor]);

  // Hydrate live RSVP counts for event cards missing poll state.
  useEffect(() => {
    const missing = messages
      .filter((m) => {
        if (m.deleted) return false;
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
      const latestOther = latestOtherMessageId(fetched, myId);
      if (latestOther != null) reportReceiptsFor(latestOther);
      return fetched;
    } catch {
      return [];
    }
  }, [groupId, myId, reportReceiptsFor]);

  const fetchMissed = useCallback(async () => {
    const existing = messagesRef.current.filter((m) => !m._optimistic);
    const lastId = existing.length > 0 ? existing[existing.length - 1].id : null;
    if (lastId == null) {
      await reloadLatest();
      return;
    }
    try {
      const page = await getGroupMessages(groupId, { afterId: lastId, limit: PAGE_SIZE });
      if (page?.messages?.length > 0) {
        setMessages((prev) => mergeMessages(prev, page.messages));
        const latestOther = latestOtherMessageId(page.messages, myId);
        if (latestOther != null) reportReceiptsFor(latestOther);
      }
    } catch {
      // Will retry on next reconnect
    }
  }, [groupId, myId, reloadLatest, reportReceiptsFor]);

  // Refreshes authoritative event metadata (title, description, location, time, reminder offsets)
  // so edits made on another client show up immediately without stale eventMeta shadowing.
  const refreshEventMeta = useCallback(async (eventId) => {
    if (!eventId) return;
    const key = normalizeId(eventId);
    try {
      const ev = await getEvent(eventId);
      if (!ev) return;
      setEventMetaById((prev) => {
        const existing = prev[key];
        const sameSchedule = existing
          && existing.startDateTime === ev.startDateTime
          && JSON.stringify(existing.reminderOffsetsMinutes ?? []) === JSON.stringify(ev.reminderOffsetsMinutes ?? []);
        return {
          ...prev,
          [key]: {
            startDateTime: ev.startDateTime,
            reminderOffsetsMinutes: ev.reminderOffsetsMinutes ?? [],
            timeZone: ev.timeZone,
            reminderReached: sameSchedule ? Boolean(existing.reminderReached) : false,
          },
        };
      });
      setMessages((prev) =>
        applyPollUpdate(
          prev,
          ev.eventId ?? eventId,
          {
            title: ev.title,
            description: ev.description ?? '',
            location: ev.location,
            startDateTime: ev.startDateTime,
            endDateTime: ev.endDateTime,
            eventStatus: ev.status,
            updatedAt: ev.updatedAt,
          },
          { authoritative: true },
        ),
      );
      setNowMs(Date.now());
    } catch {
      // Non-fatal: next reconnect or manual open retries
    }
  }, []);

  useEffect(() => {
    let cancelled = false;
    hydratedEventsRef.current.clear();
    hydratedMetaRef.current.clear();
    setEventMetaById({});
    lastDeliveredRef.current = 0;
    lastReadRef.current = 0;
    inFlightDeliveredRef.current = 0;
    inFlightReadRef.current = 0;
    setMessages([]);
    setReceipts([]);
    setTypers({});
    setReplyTo(null);
    setEditingMessage(null);
    setSearchOpen(false);
    setPaging({ oldestId: null, hasMore: false });
    setError('');
    setNotice('');
    setLoading(true);

    getGroupMessages(groupId, { limit: PAGE_SIZE })
      .then((page) => {
        if (cancelled) return;
        const fetched = page?.messages ?? [];
        setMessages((prev) => mergeMessages(prev, fetched));
        setPaging({
          oldestId: page?.oldestId ?? null,
          hasMore: Boolean(page?.hasMore),
        });
        const latestOther = latestOtherMessageId(fetched, myId);
        if (latestOther != null) reportReceiptsFor(latestOther);
      })
      .catch((err) => {
        if (!cancelled) setError(describeError(err));
      })
      .finally(() => {
        if (!cancelled) setLoading(false);
      });

    getGroupReadReceipts(groupId)
      .then((rows) => {
        if (cancelled || !Array.isArray(rows)) return;
        setReceipts(rows);
        const mine = rows.find((r) => normalizeId(r?.userId) === myId);
        if (mine) {
          lastDeliveredRef.current = Math.max(lastDeliveredRef.current, Number(mine.lastDeliveredMessageId ?? 0));
          lastReadRef.current = Math.max(lastReadRef.current, Number(mine.lastReadMessageId ?? 0));
        }
      })
      .catch(() => {});

    chatSocket?.subscribeGroup(groupId, {
      onMessage: (payload) => {
        if (!payload) return;
        if (payload.type === 'POLL_UPDATED' && payload.eventId) {
          const key = normalizeId(payload.eventId);
          setMessages((prev) => applyPollUpdate(prev, payload.eventId, payload));
          // Immediately update schedule metadata from the broadcast, then pull full authoritative event
          // (including description and reminderOffsetsMinutes) from event-service.
          if (payload.startDateTime) {
            setEventMetaById((prev) => ({
              ...prev,
              [key]: {
                ...(prev[key] || {}),
                startDateTime: payload.startDateTime,
              },
            }));
          }
          refreshEventMeta(payload.eventId);
          return;
        }
        if (payload.type === 'MESSAGE_EDITED') {
          setMessages((prev) => applyMessageEdit(prev, payload));
          return;
        }
        if (payload.type === 'MESSAGE_DELETED') {
          setMessages((prev) => applyMessageDelete(prev, payload));
          return;
        }
        if (payload.type === 'READ_RECEIPT_UPDATED' || payload.type === 'DELIVERY_RECEIPT_UPDATED') {
          setReceipts((prev) => applyReceiptUpdate(prev, payload));
          return;
        }
        if (payload.id == null) return;
        setMessages((prev) => mergeMessages(prev, [payload]));
        if (normalizeId(payload.senderId) !== myId) {
          reportReceiptsFor(payload.id);
        }
      },
      onTyping: (event) => {
        if (!event?.userId || normalizeId(event.userId) === myId) return;
        const uid = normalizeId(event.userId);
        setTypers((prev) => {
          const next = { ...prev };
          if (!event.typing) {
            delete next[uid];
          } else {
            const expiresAtMs = event.expiresAt ? Date.parse(event.expiresAt) : Date.now() + 5000;
            next[uid] = { displayName: event.displayName || 'Someone', expiresAtMs };
          }
          return next;
        });
      },
      onAck: (ack) => {
        if (ack?.groupId && normalizeId(ack.groupId) !== normalizeId(groupId)) return;
        setMessages((prev) => applyAck(prev, ack));
      },
      onError: (detail) => setError(detail),
    });

    return () => {
      cancelled = true;
    };
  }, [groupId, chatSocket, myId, reportReceiptsFor, refreshEventMeta]);

  const refreshAllPolls = useCallback(async () => {
    const eventIds = Array.from(new Set(messagesRef.current.map(eventIdOf).filter(Boolean)));
    for (const eid of eventIds) {
      refreshEventMeta(eid);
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
        // Non-fatal
      }
    }
  }, [myId, refreshEventMeta]);

  // Hydrate event reminder offsets so "Start call" unlocks dynamically at reminder time.
  useEffect(() => {
    const missing = messages
      .filter((m) => !m.deleted)
      .map(eventIdOf)
      .filter((eid) => eid && !hydratedMetaRef.current.has(normalizeId(eid)));
    if (missing.length === 0) return undefined;
    let cancelled = false;
    for (const eid of missing) {
      const key = normalizeId(eid);
      hydratedMetaRef.current.add(key);
      getEvent(eid)
        .then((ev) => {
          if (cancelled || !ev) return;
          setEventMetaById((prev) => ({
            ...prev,
            [key]: {
              ...(prev[key] || {}),
              startDateTime: ev.startDateTime,
              reminderOffsetsMinutes: ev.reminderOffsetsMinutes ?? [],
              timeZone: ev.timeZone,
            },
          }));
        })
        .catch(() => {
          hydratedMetaRef.current.delete(key);
        });
    }
    return () => {
      cancelled = true;
    };
  }, [messages]);

  // Schedule a precise timer for the earliest upcoming reminder unlock + 15s fallback tick.
  useEffect(() => {
    const now = Date.now();
    let nextUnlock = null;
    for (const meta of Object.values(eventMetaById)) {
      if (meta?.reminderReached) continue;
      const opensAt = computeCallAvailableAt(meta?.startDateTime, meta?.reminderOffsetsMinutes);
      if (opensAt != null && opensAt > now && (nextUnlock == null || opensAt < nextUnlock)) {
        nextUnlock = opensAt;
      }
    }
    const interval = setInterval(() => setNowMs(Date.now()), 5_000);
    let timeout = null;
    if (nextUnlock != null) {
      const delay = Math.min(2_147_483_000, Math.max(500, nextUnlock - now + 200));
      timeout = setTimeout(() => setNowMs(Date.now()), delay);
    }
    return () => {
      clearInterval(interval);
      if (timeout != null) clearTimeout(timeout);
    };
  }, [eventMetaById, nowMs]);

  const refreshActiveCalls = useCallback(async () => {
    if (!groupId) return;
    try {
      const list = await getActiveCalls(groupId);
      setActiveCallsByEvent(indexActiveCallsByEvent(list));
    } catch {
      // Non-fatal: next live event or reconnect will retry
    }
  }, [groupId]);

  useEffect(() => {
    let cancelled = false;
    setActiveCallsByEvent({});
    getActiveCalls(groupId)
      .then((list) => {
        if (!cancelled) setActiveCallsByEvent(indexActiveCallsByEvent(list));
      })
      .catch(() => {});
    return () => {
      cancelled = true;
    };
  }, [groupId]);

  // Live CALL_STARTED / CALL_ENDED / EVENT_REMINDER updates from notification-service /topic/groups/{groupId}.
  useEffect(() => {
    if (!subscribeGroup || !groupId) return undefined;
    return subscribeGroup(groupId, (event) => {
      if (event?.type === 'CALL_STARTED') {
        setActiveCallsByEvent((prev) => applyLiveCallEvent(prev, event));
        refreshActiveCalls();
      } else if (event?.type === 'CALL_ENDED') {
        setActiveCallsByEvent((prev) => applyLiveCallEvent(prev, event));
      } else if (event?.type === 'EVENT_REMINDER' && event?.payload?.eventId) {
        const key = normalizeId(event.payload.eventId);
        setEventMetaById((prev) => ({
          ...prev,
          [key]: {
            ...(prev[key] || {}),
            startDateTime: event.payload.startDateTime ?? prev[key]?.startDateTime,
            reminderReached: true,
          },
        }));
        setNowMs(Date.now());
        if (event.payload.message) {
          setNotice(event.payload.message);
        }
      }
    });
  }, [subscribeGroup, groupId, refreshActiveCalls]);

  const prevLiveStatusRef = useRef(liveStatus);
  useEffect(() => {
    if (prevLiveStatusRef.current !== 'live' && liveStatus === 'live') {
      refreshActiveCalls();
    }
    prevLiveStatusRef.current = liveStatus;
  }, [liveStatus, refreshActiveCalls]);

  const prevStatusRef = useRef(connectionStatus);
  useEffect(() => {
    if (prevStatusRef.current !== 'connected' && connectionStatus === 'connected' && messagesRef.current.length > 0) {
      fetchMissed();
      refreshAllPolls();
      getGroupReadReceipts(groupId)
        .then((rows) => {
          if (Array.isArray(rows)) setReceipts(rows);
        })
        .catch(() => {});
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
    (content, options = {}) => {
      if (!chatSocket) return false;
      const clientMessageId = makeClientMessageId();
      try {
        setError('');
        setNotice('');
        const optimistic = {
          id: `tmp-${clientMessageId}`,
          _optimistic: true,
          clientMessageId,
          groupId,
          senderId: session.userId,
          senderUsername: session.name || 'You',
          messageType: options.attachmentIds?.length ? 'ATTACHMENT' : 'TEXT',
          content,
          createdAt: new Date().toISOString(),
          replyToMessageId: options.replyToMessageId ?? null,
          replyTo: replyTo ? {
            id: replyTo.id,
            senderId: replyTo.senderId,
            senderUsername: replyTo.senderUsername,
            contentPreview: replyTo.content,
            deleted: false,
          } : null,
          attachments: options.attachmentsMeta ?? [],
        };
        setMessages((prev) => mergeMessages(prev, [optimistic]));
        chatSocket.sendMessage(groupId, content, {
          clientMessageId,
          replyToMessageId: options.replyToMessageId,
          attachmentIds: options.attachmentIds,
        });
        return true;
      } catch (err) {
        setMessages((prev) => prev.filter((m) => m.clientMessageId !== clientMessageId));
        setError(err?.message || 'Could not send message. Please check your connection.');
        return false;
      }
    },
    [chatSocket, groupId, session.userId, session.name, replyTo],
  );

  const handleSaveEdit = useCallback(async (messageId, newContent) => {
    try {
      setError('');
      const updated = await editGroupMessage(groupId, messageId, newContent);
      setMessages((prev) => applyMessageEdit(prev, {
        messageId: updated.id,
        content: updated.content,
        editedAt: updated.editedAt,
      }));
      return true;
    } catch (err) {
      setError(describeError(err));
      return false;
    }
  }, [groupId]);

  const handleDelete = useCallback(async (message) => {
    try {
      setError('');
      const tombstone = await deleteGroupMessage(groupId, message.id);
      setMessages((prev) => applyMessageDelete(prev, {
        messageId: tombstone.id,
        deletedAt: tombstone.deletedAt,
      }));
    } catch (err) {
      setError(describeError(err));
    }
  }, [groupId]);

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
      refreshActiveCalls();
    } catch (err) {
      setError(describeError(err, {
        403: 'Only group members can vote on this event.',
        409: err?.data?.code === 'RSVP_DEADLINE_PASSED'
          ? 'The RSVP deadline for this event has passed.'
          : 'This event is no longer open for RSVP.',
      }));
    } finally {
      setVotingEventId(null);
    }
  }, [refreshActiveCalls]);

  const handleStartEventCall = useCallback(async (eventId) => {
    try {
      setError('');
      const call = await startEventCall(eventId);
      if (call?.callId) {
        navigate(`/calls/${call.callId}`);
      }
    } catch (err) {
      setError(describeError(err, {
        403: 'Only the event creator can start a call.',
        409: 'This event is not open for a call.',
      }));
    }
  }, [navigate]);

  const handleJoinEventCall = useCallback((callId) => {
    if (callId) navigate(`/calls/${callId}`);
  }, [navigate]);

  const handleEventCreated = useCallback(
    async (event) => {
      if (!event?.eventId) return;
      await new Promise((resolve) => setTimeout(resolve, 450));
      const latest = await reloadLatest();
      const target = normalizeId(event.eventId);
      const alreadyPresent =
        latest.some((m) => normalizeId(eventIdOf(m)) === target) ||
        messagesRef.current.some((m) => normalizeId(eventIdOf(m)) === target);
      if (alreadyPresent) return;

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
  const typingText = formatTypingText(Object.values(typers));

  return (
    <section className="group-chat" aria-label="Group chat">
      <div className="group-chat__status-bar">
        <div className="group-chat__tools">
          <button
            type="button"
            className="chat-tool-btn"
            aria-expanded={searchOpen}
            onClick={() => setSearchOpen((v) => !v)}
          >
            {searchOpen ? 'Hide search' : 'Search'}
          </button>
          {isAdmin && (
            <Link className="chat-tool-btn" to="/moderation">
              Moderation
            </Link>
          )}
        </div>
        <span className={`chat-status chat-status--${connectionStatus}`}>
          <span className="chat-status__dot" aria-hidden="true" />
          {STATUS_LABELS[connectionStatus] ?? connectionStatus}
        </span>
      </div>

      {searchOpen && <ChatSearchBar groupId={groupId} onClose={() => setSearchOpen(false)} />}

      {accountConflict && (
        <div className="chat-banner" role="alert">
          <span>
            Another tab signed in as a different account (shared browser storage). To test two users side by side,
            open the second user in an Incognito/Private window or a separate browser profile, then refresh.
          </span>
        </div>
      )}

      {error && (
        <div className="chat-banner" role="alert">
          <span>{error}</span>
          <button type="button" aria-label="Dismiss error" onClick={() => setError('')}>×</button>
        </div>
      )}

      {notice && (
        <div className="chat-notice" role="status">
          <span>{notice}</span>
          <button type="button" aria-label="Dismiss notice" onClick={() => setNotice('')}>×</button>
        </div>
      )}

      <MessageList
        groupId={groupId}
        messages={messages}
        myId={myId}
        members={members}
        receipts={receipts}
        loading={loading}
        loadingOlder={loadingOlder}
        hasMore={paging.hasMore}
        votingEventId={votingEventId}
        activeCallsByEvent={activeCallsByEvent}
        eventMetaById={eventMetaById}
        nowMs={nowMs}
        onLoadOlder={handleLoadOlder}
        onVoteRsvp={handleVoteRsvp}
        onViewResponses={(eventId, title) => setResponsesEvent({ eventId, title })}
        onEditEvent={(eventId) => setEditingEventId(eventId)}
        onStartEventCall={handleStartEventCall}
        onJoinEventCall={handleJoinEventCall}
        onReply={(msg) => {
          setEditingMessage(null);
          setReplyTo(msg);
        }}
        onEdit={(msg) => {
          setReplyTo(null);
          setEditingMessage(msg);
        }}
        onDelete={handleDelete}
        onReport={(msg) => setReportMessage(msg)}
      />

      {typingText && (
        <div className="chat-typing" role="status" aria-live="polite">{typingText}</div>
      )}

      <MessageInput
        groupId={groupId}
        disabled={!canSend}
        replyTo={replyTo}
        editingMessage={editingMessage}
        onCancelReply={() => setReplyTo(null)}
        onCancelEdit={() => setEditingMessage(null)}
        onSend={handleSend}
        onSaveEdit={handleSaveEdit}
        onTyping={(isTyping) => chatSocket?.sendTyping(groupId, isTyping)}
        onError={setError}
        onPlanEvent={onPlanEvent}
      />

      <PlanEventDialog
        open={planEventOpen}
        onClose={onClosePlanEvent}
        groupId={groupId}
        onCreated={handleEventCreated}
      />

      <PlanEventDialog
        open={Boolean(editingEventId)}
        onClose={() => setEditingEventId(null)}
        groupId={groupId}
        eventId={editingEventId}
        onUpdated={(updated) => {
          if (!updated?.eventId) return;
          const key = normalizeId(updated.eventId);
          setEventMetaById((prev) => ({
            ...prev,
            [key]: {
              startDateTime: updated.startDateTime,
              reminderOffsetsMinutes: updated.reminderOffsetsMinutes ?? [],
              timeZone: updated.timeZone,
              reminderReached: false,
            },
          }));
          setNowMs(Date.now());
          setMessages((prev) =>
            applyPollUpdate(
              prev,
              updated.eventId,
              {
                title: updated.title,
                description: updated.description ?? '',
                location: updated.location,
                startDateTime: updated.startDateTime,
                endDateTime: updated.endDateTime,
                eventStatus: updated.status,
                updatedAt: updated.updatedAt,
              },
              { authoritative: true },
            ),
          );
          setNotice('Event updated. Existing RSVPs were kept.');
        }}
      />

      <ReportMessageDialog
        open={Boolean(reportMessage)}
        onClose={() => setReportMessage(null)}
        groupId={groupId}
        message={reportMessage}
        onReported={() => setNotice('Report submitted to moderators.')}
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
