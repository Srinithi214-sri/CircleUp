// Pure chat helpers shared by ChatPage, components, and unit tests.
const dayLabelFormat = new Intl.DateTimeFormat('en-GB', { day: 'numeric', month: 'short' });
const timeFormat = new Intl.DateTimeFormat('en-GB', { hour: '2-digit', minute: '2-digit', hour12: false });

export const TOMBSTONE_TEXT = 'This message was deleted';

export function normalizeId(id) {
  return String(id ?? '').toLowerCase();
}

/**
 * Merges REST-loaded and WebSocket-delivered messages without duplicates,
 * ordered strictly oldest-first by numeric server sequence id.
 * Drops optimistic client-only placeholders when their matching clientMessageId arrives.
 */
export function mergeMessages(existing = [], incoming = []) {
  const incomingClientIds = new Set(
    incoming.filter((m) => m && m.clientMessageId && m.id != null).map((m) => m.clientMessageId),
  );
  const byId = new Map();
  const pending = [];

  for (const msg of existing) {
    if (!msg) continue;
    if (msg._optimistic) {
      if (msg.clientMessageId && incomingClientIds.has(msg.clientMessageId)) continue;
      pending.push(msg);
      continue;
    }
    if (msg.id != null) byId.set(String(msg.id), msg);
  }
  for (const msg of incoming) {
    if (!msg) continue;
    if (msg._optimistic) {
      if (!msg.clientMessageId || !incomingClientIds.has(msg.clientMessageId)) {
        const exists = pending.some((p) => p.clientMessageId === msg.clientMessageId);
        if (!exists) pending.push(msg);
      }
      continue;
    }
    if (msg.id != null) byId.set(String(msg.id), msg);
  }

  const persisted = Array.from(byId.values()).sort((a, b) => Number(a.id) - Number(b.id));
  return [...persisted, ...pending];
}

/** Applies a MESSAGE_EDITED broadcast event in place. */
export function applyMessageEdit(messages = [], event) {
  if (!event || event.messageId == null) return messages;
  const targetId = String(event.messageId);
  return messages.map((msg) => {
    if (String(msg.id) !== targetId) return msg;
    return {
      ...msg,
      content: event.content ?? msg.content,
      editedAt: event.editedAt ?? msg.editedAt,
    };
  });
}

/** Applies a MESSAGE_DELETED broadcast event in place and masks reply previews pointing to it. */
export function applyMessageDelete(messages = [], event) {
  if (!event || event.messageId == null) return messages;
  const targetId = String(event.messageId);
  return messages.map((msg) => {
    if (String(msg.id) === targetId) {
      return {
        ...msg,
        content: TOMBSTONE_TEXT,
        deleted: true,
        deletedAt: event.deletedAt ?? msg.deletedAt,
        attachments: [],
        poll: null,
        metadata: null,
      };
    }
    if (msg.replyTo && String(msg.replyTo.id) === targetId) {
      return {
        ...msg,
        replyTo: {
          ...msg.replyTo,
          contentPreview: TOMBSTONE_TEXT,
          deleted: true,
        },
      };
    }
    return msg;
  });
}

/** Reconciles an optimistic clientMessageId entry with its server SAVED ack. */
export function applyAck(messages = [], ack) {
  if (!ack?.clientMessageId || ack.messageId == null) return messages;
  const alreadyPersisted = messages.some((m) => !m._optimistic && String(m.id) === String(ack.messageId));
  if (alreadyPersisted) {
    return messages.filter((m) => !(m._optimistic && m.clientMessageId === ack.clientMessageId));
  }
  return messages.map((m) => {
    if (!m._optimistic || m.clientMessageId !== ack.clientMessageId) return m;
    return {
      ...m,
      id: ack.messageId,
      createdAt: ack.createdAt ?? m.createdAt,
      _optimistic: false,
    };
  });
}

/**
 * Computes delivery state for the caller's own message using group read/delivered watermarks:
 * - 'sending':   optimistic client-side placeholder before server ack
 * - 'read':      ALL other group members have lastReadMessageId >= msg.id (blue double tick)
 * - 'delivered': ALL other members received it, not yet read by all (grey double tick)
 * - 'saved':     reached the server, not yet delivered to everyone (single grey tick)
 * As in WhatsApp, people who joined after the message was sent don't count.
 */
export function computeMessageDeliveryStatus(msg, receipts = [], myId, members = []) {
  if (!msg) return 'saved';
  if (msg._optimistic) return 'sending';
  const myKey = normalizeId(myId);
  const msgId = Number(msg.id);

  const byUser = new Map();
  for (const r of receipts ?? []) {
    if (r?.userId) byUser.set(normalizeId(r.userId), r);
  }

  const otherMemberIds = Array.from(new Set(
    (members ?? [])
      .filter((m) => !(Date.parse(m?.joinedAt) > Date.parse(msg.createdAt)))
      .map((m) => normalizeId(m?.userId ?? m?.id))
      .filter((uid) => uid && uid !== myKey),
  ));

  if (members?.length > 0) {
    if (otherMemberIds.length === 0) return 'saved';
    const allRead = otherMemberIds.every((uid) => Number(byUser.get(uid)?.lastReadMessageId ?? 0) >= msgId);
    if (allRead) return 'read';
    const allDelivered = otherMemberIds.every((uid) => {
      const r = byUser.get(uid);
      return Number(r?.lastDeliveredMessageId ?? 0) >= msgId || Number(r?.lastReadMessageId ?? 0) >= msgId;
    });
    return allDelivered ? 'delivered' : 'saved';
  }

  // Fallback when caller does not supply group members (e.g. standalone unit tests).
  const others = Array.from(byUser.entries())
    .filter(([uid]) => uid !== myKey)
    .map(([, r]) => r);
  if (others.length === 0) return 'saved';
  if (others.every((r) => Number(r.lastReadMessageId ?? 0) >= msgId)) return 'read';
  if (others.every((r) => Number(r.lastDeliveredMessageId ?? 0) >= msgId || Number(r.lastReadMessageId ?? 0) >= msgId)) {
    return 'delivered';
  }
  return 'saved';
}

/** Returns the highest persisted message ID authored by someone other than myId, or null. */
export function latestOtherMessageId(messages = [], myId) {
  const myKey = normalizeId(myId);
  let max = null;
  for (const m of messages ?? []) {
    if (!m || m._optimistic || m.id == null) continue;
    if (normalizeId(m.senderId) === myKey) continue;
    const id = Number(m.id);
    if (Number.isFinite(id) && (max === null || id > max)) {
      max = id;
    }
  }
  return max;
}

/** Merges a READ_RECEIPT_UPDATED / DELIVERY_RECEIPT_UPDATED event without ever regressing watermarks. */
export function applyReceiptUpdate(receipts = [], event) {
  if (!event?.userId) return receipts;
  const uid = normalizeId(event.userId);
  const existing = (receipts ?? []).find((r) => r && normalizeId(r.userId) === uid);
  const next = {
    groupId: event.groupId ?? existing?.groupId,
    userId: event.userId,
    lastDeliveredMessageId: Math.max(
      Number(existing?.lastDeliveredMessageId ?? 0),
      Number(event.lastDeliveredMessageId ?? 0),
    ),
    lastReadMessageId: Math.max(
      Number(existing?.lastReadMessageId ?? 0),
      Number(event.lastReadMessageId ?? 0),
    ),
  };
  const rest = (receipts ?? []).filter((r) => r && normalizeId(r.userId) !== uid);
  return [...rest, next];
}

/** Formats active typing indicator text cleanly. */
export function formatTypingText(typers = []) {
  const names = (typers ?? []).map((t) => t.displayName || 'Someone').filter(Boolean);
  if (names.length === 0) return '';
  if (names.length === 1) return `${names[0]} is typing…`;
  if (names.length === 2) return `${names[0]} and ${names[1]} are typing…`;
  return `${names[0]}, ${names[1]} and ${names.length - 2} other${names.length - 2 === 1 ? '' : 's'} are typing…`;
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
 */
export function applyPollUpdate(messages = [], eventId, updatePayload, { authoritative = false } = {}) {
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
    if (!authoritative && incomingTs && existingTs && incomingTs < existingTs) {
      return msg;
    }
    const hasDescription = Object.prototype.hasOwnProperty.call(incoming, 'description')
      && incoming.description !== undefined;
    return {
      ...msg,
      poll: {
        ...existingPoll,
        eventId: existingPoll.eventId ?? incoming.eventId ?? msgEventId,
        title: incoming.title || existingPoll.title || msg.metadata?.title || msg.content,
        description: hasDescription
          ? (incoming.description ?? '')
          : (existingPoll.description ?? msg.metadata?.description),
        location: incoming.location || existingPoll.location || msg.metadata?.location,
        startDateTime: incoming.startDateTime || existingPoll.startDateTime || msg.metadata?.startDateTime,
        endDateTime: incoming.endDateTime || existingPoll.endDateTime || msg.metadata?.endDateTime,
        eventStatus: incoming.eventStatus || existingPoll.eventStatus,
        counts: incoming.counts ? normalizePollCounts(incoming.counts) : normalizePollCounts(existingPoll.counts),
        myVote: incoming.myVote !== undefined ? incoming.myVote : existingPoll.myVote,
        updatedAt: authoritative
          ? (existingPoll.updatedAt || incoming.updatedAt)
          : (incoming.updatedAt || existingPoll.updatedAt),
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

/** Returns a group's unread notifications of every type (events, expenses, payments...). */
export function unreadNotificationsForGroup(notifications, groupId) {
  const key = normalizeId(groupId);
  return (notifications ?? []).filter((n) => n && !n.read && key && normalizeId(n.groupId) === key);
}

/** Returns unread CHAT notifications belonging to a specific group. */
export function unreadChatNotificationsForGroup(notifications = [], groupId) {
  if (!groupId) return [];
  const key = normalizeId(groupId);
  return (notifications ?? []).filter(
    (n) => n && !n.read && n.type === 'CHAT' && normalizeId(n.groupId) === key,
  );
}

/** Short sidebar preview for a group's latest message (handles text, photo, file, deleted, and activities). */
export function latestPreviewText(lastMessage, myId) {
  if (!lastMessage) return '';
  if (lastMessage.deleted) return TOMBSTONE_TEXT;
  const isMine = myId && normalizeId(lastMessage.senderId) === normalizeId(myId);
  const sender = isMine ? 'You' : (lastMessage.senderUsername || 'Member');
  if (lastMessage.messageType === 'EVENT_POLL') {
    const title = lastMessage.poll?.title || lastMessage.content || 'Event poll';
    return `Event: ${title}`;
  }
  if (lastMessage.messageType === 'EVENT_ACTIVITY') {
    const title = lastMessage.metadata?.title || lastMessage.content || 'Event';
    return `Event: ${title}`;
  }
  if (lastMessage.messageType === 'EXPENSE_ACTIVITY' && lastMessage.metadata?.expenseDeleted) {
    return 'This expense was deleted.';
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
  const attachments = Array.isArray(lastMessage.attachments) ? lastMessage.attachments : [];
  if (attachments.length > 0 || lastMessage.messageType === 'ATTACHMENT') {
    const first = attachments[0];
    const isImage = !first?.contentType || String(first.contentType).toLowerCase().startsWith('image/');
    if (text) return `${sender}: ${text}`;
    if (isImage) return `${sender}: Photo`;
    const fileLabel = first?.originalFilename ? `File: ${first.originalFilename}` : 'File';
    return `${sender}: ${fileLabel}`;
  }
  if (!text) return '';
  return `${sender}: ${text}`;
}

/** Indexes POST /chat/summaries response by lowercase groupId. */
export function indexSummaries(list = []) {
  const map = {};
  if (!Array.isArray(list)) return map;
  for (const item of list) {
    if (!item?.groupId) continue;
    map[normalizeId(item.groupId)] = {
      groupId: item.groupId,
      lastMessage: item.lastMessage ?? null,
      unreadCount: Math.max(0, Number(item.unreadCount ?? 0)),
      lastReadMessageId: Math.max(0, Number(item.lastReadMessageId ?? 0)),
    };
  }
  return map;
}

/**
 * Applies a live GROUP_MESSAGE_UPDATED event from /user/queue/summaries.
 * Increments unreadCount only for genuinely new non-deleted messages from others
 * when the group isn't actively open and visible.
 */
export function applyGroupMessageSummary(summaries = {}, event, { myId, activeGroupId, pageVisible = true } = {}) {
  if (!event?.groupId || !event.lastMessage) return summaries;
  const key = normalizeId(event.groupId);
  const existing = summaries[key] ?? {
    groupId: event.groupId,
    lastMessage: null,
    unreadCount: 0,
    lastReadMessageId: 0,
  };
  const incoming = event.lastMessage;
  const incomingId = Number(incoming.id ?? 0);
  const prevId = Number(existing.lastMessage?.id ?? 0);
  const isNewer = incomingId > prevId;
  const isSameMessage = incomingId === prevId && prevId > 0;
  if (incomingId > 0 && prevId > 0 && incomingId < prevId) {
    return summaries;
  }
  const fromMe = myId && normalizeId(incoming.senderId ?? event.senderId) === normalizeId(myId);
  const viewingNow = pageVisible && activeGroupId && normalizeId(activeGroupId) === key;
  const isSystem = incoming.messageType === 'SYSTEM';
  let unreadCount = existing.unreadCount;
  if (isNewer && !fromMe && !incoming.deleted && !isSystem && !viewingNow && incomingId > existing.lastReadMessageId) {
    unreadCount = existing.unreadCount + 1;
  } else if (isSameMessage && incoming.deleted && incomingId > existing.lastReadMessageId && !fromMe) {
    unreadCount = Math.max(0, existing.unreadCount - 1);
  }
  return {
    ...summaries,
    [key]: {
      ...existing,
      lastMessage: incoming,
      unreadCount,
    },
  };
}

/** The circle on screen never shows a badge, even before the server has saved that it was read. */
export function clearGroupUnread(summaries = {}, groupId) {
  const key = normalizeId(groupId);
  if (!summaries[key]?.unreadCount) return summaries;
  return { ...summaries, [key]: { ...summaries[key], unreadCount: 0 } };
}

/**
 * Applies a GROUP_READ_UPDATED event (local or cross-tab / STOMP).
 * Only other people's messages are marked read, so when the latest message is yours the read id stays below it.
 */
export function applyGroupReadSummary(summaries = {}, groupId, lastReadMessageId, { myId } = {}) {
  if (!groupId) return summaries;
  const key = normalizeId(groupId);
  const existing = summaries[key];
  const nextRead = Math.max(Number(existing?.lastReadMessageId ?? 0), Number(lastReadMessageId ?? 0));
  if (!existing) {
    return {
      ...summaries,
      [key]: { groupId, lastMessage: null, unreadCount: 0, lastReadMessageId: nextRead },
    };
  }
  const latestId = Number(existing.lastMessage?.id ?? 0);
  const latestIsMine = Boolean(myId) && normalizeId(existing.lastMessage?.senderId) === normalizeId(myId);
  const nextUnread = latestIsMine || latestId <= nextRead ? 0 : existing.unreadCount;
  if (nextRead === existing.lastReadMessageId && nextUnread === existing.unreadCount) {
    return summaries;
  }
  return {
    ...summaries,
    [key]: {
      ...existing,
      lastReadMessageId: nextRead,
      unreadCount: nextUnread,
    },
  };
}

/** When something last happened in a circle: its latest message, or you joining it if that was later. */
function lastActivity(circle, lastMessage) {
  return Math.max(Date.parse(lastMessage?.createdAt) || 0, Date.parse(circle.joinedAt) || 0);
}

/** Sorts circles by latest activity, newest first, so a new circle starts at the top even before its first message. */
export function sortCirclesByLatestMessage(circles = [], summaries = {}) {
  return [...circles].sort((a, b) => {
    const sa = summaries[normalizeId(a.groupId)]?.lastMessage;
    const sb = summaries[normalizeId(b.groupId)]?.lastMessage;
    const ta = lastActivity(a, sa);
    const tb = lastActivity(b, sb);
    if (tb !== ta) return tb - ta;
    return Number(sb?.id ?? 0) - Number(sa?.id ?? 0);
  });
}

/** Counts how many groups have at least one unread message. */
export function countUnreadGroups(circles = [], summaries = {}) {
  let count = 0;
  for (const c of circles ?? []) {
    if ((summaries[normalizeId(c.groupId)]?.unreadCount ?? 0) > 0) count += 1;
  }
  return count;
}

/** Compact relative/short time for sidebar group rows. */
export function formatSidebarTime(iso, now = new Date()) {
  const ms = Date.parse(iso);
  if (!ms) return '';
  const d = new Date(ms);
  const today = new Date(now.getFullYear(), now.getMonth(), now.getDate()).getTime();
  const target = new Date(d.getFullYear(), d.getMonth(), d.getDate()).getTime();
  const diffDays = Math.round((today - target) / 86400000);
  if (diffDays === 0) return timeFormat.format(d);
  if (diffDays === 1) return 'Yesterday';
  return dayLabelFormat.format(d);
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
