// Pure chat helpers shared by ChatPage, components, and unit tests.
const dayLabelFormat = new Intl.DateTimeFormat('en-GB', { day: 'numeric', month: 'short' });
const timeFormat = new Intl.DateTimeFormat('en-GB', { hour: '2-digit', minute: '2-digit', hour12: false });

export function normalizeId(id) {
  return String(id ?? '').toLowerCase();
}

/**
 * Merges REST-loaded and WebSocket-delivered messages without duplicates,
 * ordered strictly oldest-first by numeric server sequence id.
 */
export function mergeMessages(existing = [], incoming = []) {
  const byId = new Map();
  for (const msg of existing) {
    if (msg && msg.id != null) byId.set(String(msg.id), msg);
  }
  for (const msg of incoming) {
    if (msg && msg.id != null) byId.set(String(msg.id), msg);
  }
  return Array.from(byId.values()).sort((a, b) => Number(a.id) - Number(b.id));
}

/**
 * Normalizes poll vote counts from either chat-service ({ yes, no, maybe, total })
 * or event-service ({ yesCount, noCount, maybeCount, totalResponses }).
 */
export function normalizePollCounts(raw) {
  if (!raw) return { yes: 0, no: 0, maybe: 0, total: 0 };
  const yes = Number(raw.yes ?? raw.yesCount ?? 0);
  const no = Number(raw.no ?? raw.noCount ?? 0);
  const maybe = Number(raw.maybe ?? raw.maybeCount ?? 0);
  const total = Number(raw.total ?? raw.totalResponses ?? raw.totalCount ?? (yes + no + maybe));
  return { yes, no, maybe, total };
}

/**
 * Updates an event poll message in-place when a POLL_UPDATED WebSocket event or live fetch arrives.
 * Accepts either chat-service's flat PollBroadcastEvent or a nested { poll } object.
 * Uses updatedAt timestamp ordering so stale updates never overwrite newer results.
 */
export function applyPollUpdate(messages = [], eventId, updatePayload) {
  if (!eventId || !updatePayload) return messages;
  const target = normalizeId(eventId);
  const incoming = updatePayload.poll ?? updatePayload;
  const incomingTs = incoming.updatedAt ? Date.parse(incoming.updatedAt) : null;
  return messages.map((msg) => {
    const msgEventId = msg?.poll?.eventId ?? (msg?.messageType === 'EVENT_ACTIVITY' ? msg.referenceId : null);
    if (!msgEventId || normalizeId(msgEventId) !== target) {
      return msg;
    }
    const existingPoll = msg.poll ?? { eventId: msgEventId };
    const existingTs = existingPoll.updatedAt ? Date.parse(existingPoll.updatedAt) : null;
    if (incomingTs && existingTs && incomingTs < existingTs) {
      return msg;
    }
    return {
      ...msg,
      poll: {
        ...existingPoll,
        eventId: existingPoll.eventId ?? incoming.eventId ?? msgEventId,
        title: incoming.title || existingPoll.title || msg.metadata?.title || msg.content,
        description: incoming.description ?? existingPoll.description ?? msg.metadata?.description,
        location: incoming.location || existingPoll.location || msg.metadata?.location,
        startDateTime: incoming.startDateTime || existingPoll.startDateTime || msg.metadata?.startDateTime,
        endDateTime: incoming.endDateTime || existingPoll.endDateTime || msg.metadata?.endDateTime,
        eventStatus: incoming.eventStatus || existingPoll.eventStatus,
        counts: incoming.counts ? normalizePollCounts(incoming.counts) : normalizePollCounts(existingPoll.counts),
        myVote: incoming.myVote !== undefined ? incoming.myVote : existingPoll.myVote,
        updatedAt: incoming.updatedAt || existingPoll.updatedAt,
      },
    };
  });
}

/** Computes unread CHAT notification counts keyed by lowercase groupId. */
export function unreadCountByGroup(notifications = []) {
  const counts = {};
  for (const n of notifications ?? []) {
    if (n && !n.read && n.type === 'CHAT' && n.groupId) {
      const key = normalizeId(n.groupId);
      counts[key] = (counts[key] ?? 0) + 1;
    }
  }
  return counts;
}

/** Returns unread CHAT notifications belonging to a specific group. */
export function unreadChatNotificationsForGroup(notifications = [], groupId) {
  if (!groupId) return [];
  const key = normalizeId(groupId);
  return (notifications ?? []).filter(
    (n) => n && !n.read && n.type === 'CHAT' && normalizeId(n.groupId) === key,
  );
}

/** Short sidebar preview for a group's latest message. */
export function latestPreviewText(lastMessage, myId) {
  if (!lastMessage) return '';
  const isMine = myId && normalizeId(lastMessage.senderId) === normalizeId(myId);
  if (lastMessage.messageType === 'EVENT_POLL') {
    const title = lastMessage.poll?.title || lastMessage.content || 'Event poll';
    return `Event: ${title}`;
  }
  if (lastMessage.messageType === 'EVENT_ACTIVITY') {
    const title = lastMessage.metadata?.title || lastMessage.content || 'Event';
    return `Event: ${title}`;
  }
  if (lastMessage.messageType === 'EXPENSE_ACTIVITY') {
    const title = lastMessage.metadata?.title || lastMessage.content || 'Expense';
    return `Expense: ${title}`;
  }
  if (lastMessage.messageType === 'SYSTEM') {
    return lastMessage.content || '';
  }
  if (lastMessage.messageType === 'SETTLEMENT_ACTIVITY') {
    return lastMessage.content || 'Settlement recorded';
  }
  const text = String(lastMessage.content ?? '').replace(/\s+/g, ' ').trim();
  if (!text) return '';
  const sender = isMine ? 'You' : (lastMessage.senderUsername || 'Member');
  return `${sender}: ${text}`;
}

export function formatMessageTime(iso) {
  const time = Date.parse(iso);
  if (!time) return '';
  return timeFormat.format(time);
}

function dayKey(iso) {
  const d = new Date(iso);
  if (Number.isNaN(d.getTime())) return '';
  return `${d.getFullYear()}-${d.getMonth()}-${d.getDate()}`;
}

function dayLabel(iso, now = new Date()) {
  const d = new Date(iso);
  if (Number.isNaN(d.getTime())) return '';
  const today = new Date(now.getFullYear(), now.getMonth(), now.getDate()).getTime();
  const target = new Date(d.getFullYear(), d.getMonth(), d.getDate()).getTime();
  const diffDays = Math.round((today - target) / 86400000);
  if (diffDays === 0) return 'Today';
  if (diffDays === 1) return 'Yesterday';
  return dayLabelFormat.format(d);
}

/** Groups chronological messages under day headings for display. */
export function groupMessagesByDay(messages = [], now = new Date()) {
  const groups = [];
  for (const msg of messages) {
    const key = dayKey(msg.createdAt);
    const prev = groups[groups.length - 1];
    if (!prev || prev.key !== key) {
      groups.push({ key: key || `m-${msg.id}`, label: dayLabel(msg.createdAt, now), items: [msg] });
    } else {
      prev.items.push(msg);
    }
  }
  return groups;
}
