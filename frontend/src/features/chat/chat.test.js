import assert from 'node:assert/strict';
import { beforeEach, describe, it } from 'node:test';

function makeStorage() {
  const map = new Map();
  return {
    getItem: (key) => (map.has(key) ? map.get(key) : null),
    setItem: (key, value) => map.set(key, String(value)),
    removeItem: (key) => map.delete(key),
    clear: () => map.clear(),
  };
}

globalThis.localStorage = makeStorage();
globalThis.sessionStorage = makeStorage();

const {
  TOMBSTONE_TEXT,
  applyAck,
  applyGroupMessageSummary,
  applyGroupReadSummary,
  applyMessageDelete,
  applyMessageEdit,
  applyPollUpdate,
  applyReceiptUpdate,
  clearGroupUnread,
  computeMessageDeliveryStatus,
  countUnreadGroups,
  formatTypingText,
  indexSummaries,
  latestOtherMessageId,
  latestPreviewText,
  mergeMessages,
  sortCirclesByLatestMessage,
  unreadChatNotificationsForGroup,
  unreadCountByGroup,
  unreadNotificationsForGroup,
} = await import('./chatUtils.js');
const { createChatSocket, nextBackoffMs } = await import('./chatSocket.js');

class FakeStompClient {
  constructor(config) {
    this.config = config;
    this.reconnectDelay = config.reconnectDelay;
    this.connectHeaders = {};
    this.subscriptions = new Map();
    this.published = [];
    this.activated = false;
    this.deactivated = false;
    this.nextSubId = 1;
    FakeStompClient.lastInstance = this;
  }

  activate() {
    this.activated = true;
    this.config.beforeConnect?.();
  }

  deactivate() {
    this.deactivated = true;
  }

  subscribe(destination, callback) {
    const id = `sub-${this.nextSubId++}`;
    const entry = { id, destination, callback, unsubscribed: false };
    this.subscriptions.set(id, entry);
    return {
      id,
      unsubscribe: () => {
        entry.unsubscribed = true;
        this.subscriptions.delete(id);
      },
    };
  }

  publish(frame) {
    this.published.push(frame);
  }

  emit(destination, payload) {
    for (const sub of this.subscriptions.values()) {
      if (sub.destination === destination) {
        sub.callback({ body: JSON.stringify(payload) });
      }
    }
  }

  activeDestinations() {
    return Array.from(this.subscriptions.values()).map((s) => s.destination);
  }
}

describe('chat utilities', () => {
  it('merges REST and WebSocket messages without duplicates ordered by server id', () => {
    const rest = [
      { id: 2, content: 'second' },
      { id: 5, content: 'fifth' },
    ];
    const ws = [
      { id: 5, content: 'fifth-updated' },
      { id: 1, content: 'first' },
      { id: 10, content: 'tenth' },
    ];
    const merged = mergeMessages(rest, ws);
    assert.deepEqual(merged.map((m) => m.id), [1, 2, 5, 10]);
    assert.equal(merged[2].content, 'fifth-updated');
  });

  it('applies authoritative REST event updates even when updatedAt precedes broadcast clock, including cleared description', () => {
    const msgs = [{
      id: 1,
      messageType: 'EVENT_POLL',
      poll: {
        eventId: 'E1',
        title: 'Old Title',
        description: 'Old Desc',
        location: 'Ground A',
        startDateTime: '2027-01-10T10:00:00Z',
        updatedAt: '2027-01-01T10:00:00.500Z',
      },
    }];
    const updated = applyPollUpdate(msgs, 'e1', {
      title: 'New Title',
      description: '',
      location: 'Ground B',
      startDateTime: '2027-01-10T12:00:00Z',
      updatedAt: '2027-01-01T10:00:00.100Z',
    }, { authoritative: true });
    assert.equal(updated[0].poll.title, 'New Title');
    assert.equal(updated[0].poll.description, '');
    assert.equal(updated[0].poll.location, 'Ground B');
    assert.equal(updated[0].poll.startDateTime, '2027-01-10T12:00:00Z');
  });

  it('updates poll details in-place for flat chat-service PollBroadcastEvent ({ yes, no, maybe, total }) while preserving myVote', () => {
    const msgs = [{
      id: 1,
      messageType: 'EVENT_POLL',
      poll: { eventId: 'E1', title: 'Cricket', counts: { yes: 1, no: 0, maybe: 0, total: 1 }, myVote: 'YES' },
    }];
    const updated = applyPollUpdate(msgs, 'e1', {
      type: 'POLL_UPDATED',
      eventId: 'E1',
      eventStatus: 'SCHEDULED',
      counts: { yes: 3, no: 1, maybe: 2, total: 6 },
      updatedAt: '2026-12-26T10:00:05Z',
    });
    assert.deepEqual(updated[0].poll.counts, { yes: 3, no: 1, maybe: 2, total: 6 });
    assert.equal(updated[0].poll.myVote, 'YES');
  });

  it('updates EVENT_ACTIVITY cards from event-service RSVPSummaryResponse ({ yesCount, noCount, maybeCount, totalResponses })', () => {
    const msgs = [{
      id: 2,
      messageType: 'EVENT_ACTIVITY',
      referenceId: 'e2',
      content: 'Trek',
      metadata: { title: 'Trek', location: 'Nandi Hills' },
    }];
    const updated = applyPollUpdate(msgs, 'E2', {
      counts: { yesCount: 2, noCount: 0, maybeCount: 1, totalResponses: 3 },
      myVote: 'MAYBE',
    });
    assert.deepEqual(updated[0].poll.counts, { yes: 2, no: 0, maybe: 1, total: 3 });
    assert.equal(updated[0].poll.myVote, 'MAYBE');
    assert.equal(updated[0].poll.location, 'Nandi Hills');
  });

  it('ignores stale POLL_UPDATED frames with an older updatedAt timestamp', () => {
    const msgs = [{
      id: 3,
      messageType: 'EVENT_POLL',
      poll: {
        eventId: 'E3',
        counts: { yes: 4, no: 1, maybe: 2, total: 7 },
        myVote: 'YES',
        updatedAt: '2026-12-26T10:00:05Z',
      },
    }];
    const afterStale = applyPollUpdate(msgs, 'E3', {
      counts: { yes: 2, no: 1, maybe: 0, total: 3 },
      updatedAt: '2026-12-26T10:00:01Z',
    });
    assert.deepEqual(afterStale[0].poll.counts, { yes: 4, no: 1, maybe: 2, total: 7 });

    const afterNewer = applyPollUpdate(afterStale, 'E3', {
      counts: { yes: 5, no: 1, maybe: 1, total: 7 },
      updatedAt: '2026-12-26T10:00:09Z',
    });
    assert.deepEqual(afterNewer[0].poll.counts, { yes: 5, no: 1, maybe: 1, total: 7 });
    assert.equal(afterNewer[0].poll.myVote, 'YES');
  });

  it('computes unread CHAT counts per group and ignores read/non-chat notifications', () => {
    const items = [
      { id: '1', type: 'CHAT', groupId: 'G1', read: false },
      { id: '2', type: 'CHAT', groupId: 'g1', read: false },
      { id: '3', type: 'CHAT', groupId: 'g1', read: true },
      { id: '4', type: 'EXPENSE', groupId: 'g1', read: false },
      { id: '5', type: 'CHAT', groupId: 'g2', read: false },
    ];
    assert.deepEqual(unreadCountByGroup(items), { g1: 2, g2: 1 });
    assert.deepEqual(unreadChatNotificationsForGroup(items, 'G1').map((n) => n.id), ['1', '2']);

    const bell = [
      { id: 'a', type: 'EVENT', groupId: 'G1', read: false },
      { id: 'b', type: 'EXPENSE', groupId: 'g1', read: false },
      { id: 'c', type: 'EVENT', groupId: 'g1', read: true },
      { id: 'd', type: 'EVENT', groupId: 'g2', read: false },
    ];
    assert.deepEqual(unreadNotificationsForGroup(bell, 'g1').map((n) => n.id), ['a', 'b']);
    assert.deepEqual(unreadNotificationsForGroup(null, 'g1'), []);
  });

  it('formats sidebar message previews', () => {
    assert.equal(latestPreviewText({ senderId: 'me', senderUsername: 'Alice', content: 'hi   there' }, 'ME'), 'You: hi there');
    assert.equal(latestPreviewText({ senderId: 'other', senderUsername: 'Bob', content: 'hey' }, 'me'), 'Bob: hey');
    assert.equal(latestPreviewText({ messageType: 'EVENT_POLL', poll: { title: 'Dinner' } }, 'me'), 'Event: Dinner');
    assert.equal(latestPreviewText({ messageType: 'EVENT_ACTIVITY', metadata: { title: 'Trek' } }, 'me'), 'Event: Trek');
    assert.equal(latestPreviewText({ messageType: 'EXPENSE_ACTIVITY', metadata: { title: 'Cricket' } }, 'me'), 'Expense: Cricket');
    assert.equal(latestPreviewText({ messageType: 'SETTLEMENT_ACTIVITY', content: 'Ajay settled up with Rahul.' }, 'me'), 'Ajay settled up with Rahul.');
    assert.equal(latestPreviewText({ senderId: 'other', deleted: true, content: 'secret' }, 'me'), TOMBSTONE_TEXT);
    assert.equal(latestPreviewText({ senderId: 'me', messageType: 'ATTACHMENT', content: '' }, 'me'), 'You: Photo');
    assert.equal(latestPreviewText({
      senderId: 'other',
      senderUsername: 'Bob',
      messageType: 'ATTACHMENT',
      content: '',
      attachments: [{ contentType: 'image/png', originalFilename: 'pic.png' }],
    }, 'me'), 'Bob: Photo');
    assert.equal(latestPreviewText({
      senderId: 'other',
      senderUsername: 'Bob',
      messageType: 'ATTACHMENT',
      content: '',
      attachments: [{ contentType: 'application/pdf', originalFilename: 'rules.pdf' }],
    }, 'me'), 'Bob: File: rules.pdf');
  });

  it('tracks sidebar summaries, unread group counts, sorting, and read sync', () => {
    const initial = indexSummaries([
      {
        groupId: 'G1',
        lastMessage: { id: 10, senderId: 'other', senderUsername: 'Bob', content: 'hi', createdAt: '2026-12-30T10:00:00Z' },
        unreadCount: 2,
        lastReadMessageId: 8,
      },
      {
        groupId: 'G2',
        lastMessage: { id: 20, senderId: 'me', senderUsername: 'Me', content: 'yo', createdAt: '2026-12-30T11:00:00Z' },
        unreadCount: 0,
        lastReadMessageId: 20,
      },
    ]);

    // Sort puts G2 (11:00) before G1 (10:00) and G3 (no messages) last.
    const sorted = sortCirclesByLatestMessage([{ groupId: 'G3' }, { groupId: 'G1' }, { groupId: 'G2' }], initial);
    assert.deepEqual(sorted.map((c) => c.groupId), ['G2', 'G1', 'G3']);

    // A circle joined after those messages starts at the top, and drops once another gets a newer message.
    const withNew = [
      { groupId: 'G1', joinedAt: '2026-12-01T10:00:00Z' },
      { groupId: 'G2', joinedAt: '2026-12-01T10:00:00Z' },
      { groupId: 'G3', joinedAt: '2026-12-30T11:30:00Z' },
    ];
    assert.deepEqual(sortCirclesByLatestMessage(withNew, initial).map((c) => c.groupId), ['G3', 'G2', 'G1']);
    const afterG1 = applyGroupMessageSummary(initial, {
      groupId: 'G1',
      lastMessage: { id: 22, senderId: 'other', content: 'hey', createdAt: '2026-12-30T12:00:00Z' },
    }, { myId: 'me' });
    assert.deepEqual(sortCirclesByLatestMessage(withNew, afterG1).map((c) => c.groupId), ['G1', 'G3', 'G2']);
    assert.equal(countUnreadGroups([{ groupId: 'G1' }, { groupId: 'G2' }], initial), 1);

    // Incoming message in G2 while viewing G1 increments G2 unread count.
    const afterG2 = applyGroupMessageSummary(initial, {
      type: 'GROUP_MESSAGE_UPDATED',
      groupId: 'g2',
      lastMessage: { id: 21, senderId: 'other', senderUsername: 'Bob', content: 'new', createdAt: '2026-12-30T12:00:00Z' },
    }, { myId: 'me', activeGroupId: 'G1', pageVisible: true });
    assert.equal(afterG2.g2.unreadCount, 1);
    assert.equal(countUnreadGroups([{ groupId: 'G1' }, { groupId: 'G2' }], afterG2), 2);

    // Editing same message id does NOT increment unread count.
    const afterEdit = applyGroupMessageSummary(afterG2, {
      type: 'GROUP_MESSAGE_UPDATED',
      groupId: 'g2',
      lastMessage: { id: 21, senderId: 'other', senderUsername: 'Bob', content: 'new!', createdAt: '2026-12-30T12:00:00Z' },
    }, { myId: 'me', activeGroupId: 'G1', pageVisible: true });
    assert.equal(afterEdit.g2.unreadCount, 1);

    // Marking G2 read clears unread count cleanly.
    const afterRead = applyGroupReadSummary(afterEdit, 'G2', 21);
    assert.equal(afterRead.g2.unreadCount, 0);
    assert.equal(afterRead.g2.lastReadMessageId, 21);

    // Your own message is the latest: reading up to the last one from someone else still clears the badge.
    const mineLast = indexSummaries([{ groupId: 'G4', lastMessage: { id: 54, senderId: 'me' }, unreadCount: 3 }]);
    assert.equal(applyGroupReadSummary(mineLast, 'G4', 53, { myId: 'ME' }).g4.unreadCount, 0);

    // Opening a circle clears only its own badge.
    assert.equal(clearGroupUnread(afterG2, 'G1').g1.unreadCount, 0);
    assert.equal(clearGroupUnread(afterG2, 'G1').g2.unreadCount, 1);
    assert.equal(clearGroupUnread(afterRead, 'G2'), afterRead);
  });

  it('applies MESSAGE_EDITED, MESSAGE_DELETED, ack reconciliation, delivery status, and typing text', () => {
    const msgs = [
      { id: 1, content: 'hello', senderId: 'me' },
      { id: 2, content: 'reply', senderId: 'other', replyTo: { id: 1, contentPreview: 'hello', deleted: false } },
      { id: 'tmp-1', _optimistic: true, clientMessageId: 'c-1', content: 'pending', senderId: 'me' },
    ];
    const edited = applyMessageEdit(msgs, { messageId: 1, content: 'hello!', editedAt: '2026-12-29T10:00:00Z' });
    assert.equal(edited[0].content, 'hello!');
    assert.equal(edited[0].editedAt, '2026-12-29T10:00:00Z');

    const deleted = applyMessageDelete(edited, { messageId: 1, deletedAt: '2026-12-29T10:01:00Z' });
    assert.equal(deleted[0].deleted, true);
    assert.equal(deleted[0].content, TOMBSTONE_TEXT);
    assert.equal(deleted[1].replyTo.deleted, true);
    assert.equal(deleted[1].replyTo.contentPreview, TOMBSTONE_TEXT);

    const acked = applyAck(deleted, { clientMessageId: 'c-1', messageId: 3, createdAt: '2026-12-29T10:02:00Z' });
    assert.equal(acked[2].id, 3);
    assert.equal(acked[2]._optimistic, false);

    assert.equal(computeMessageDeliveryStatus({ id: 'tmp', _optimistic: true }, [], 'me'), 'sending');
    assert.equal(computeMessageDeliveryStatus({ id: 5 }, [{ userId: 'other', lastDeliveredMessageId: 4, lastReadMessageId: 2 }], 'me'), 'saved');
    assert.equal(computeMessageDeliveryStatus({ id: 5 }, [{ userId: 'other', lastDeliveredMessageId: 5, lastReadMessageId: 2 }], 'me'), 'delivered');
    assert.equal(computeMessageDeliveryStatus({ id: 5 }, [{ userId: 'other', lastDeliveredMessageId: 5, lastReadMessageId: 5 }], 'me'), 'read');

    const afterRead = applyReceiptUpdate([], { groupId: 'g1', userId: 'other', lastDeliveredMessageId: 10, lastReadMessageId: 10 });
    const afterStale = applyReceiptUpdate(afterRead, { groupId: 'g1', userId: 'OTHER', lastDeliveredMessageId: 8, lastReadMessageId: 6 });
    assert.equal(afterStale[0].lastDeliveredMessageId, 10);
    assert.equal(afterStale[0].lastReadMessageId, 10);

    // Group chat: turns 'read' (white double tick) ONLY when ALL other members have read it.
    const members = [{ userId: 'me' }, { userId: 'bob' }, { userId: 'carol' }];
    assert.equal(
      computeMessageDeliveryStatus({ id: 10 }, [{ userId: 'bob', lastDeliveredMessageId: 10, lastReadMessageId: 10 }], 'me', members),
      'saved',
    );
    // Carol joined after the message was sent, so only Bob counts.
    const carolJoinedLater = [{ userId: 'me' }, { userId: 'bob' }, { userId: 'carol', joinedAt: '2026-12-30T12:00:00Z' }];
    assert.equal(
      computeMessageDeliveryStatus(
        { id: 10, createdAt: '2026-12-30T11:00:00Z' },
        [{ userId: 'bob', lastDeliveredMessageId: 10, lastReadMessageId: 10 }],
        'me',
        carolJoinedLater,
      ),
      'read',
    );
    assert.equal(
      computeMessageDeliveryStatus(
        { id: 10 },
        [
          { userId: 'bob', lastDeliveredMessageId: 10, lastReadMessageId: 10 },
          { userId: 'carol', lastDeliveredMessageId: 10, lastReadMessageId: 9 },
        ],
        'me',
        members,
      ),
      'delivered',
    );
    assert.equal(
      computeMessageDeliveryStatus(
        { id: 10 },
        [
          { userId: 'bob', lastDeliveredMessageId: 10, lastReadMessageId: 10 },
          { userId: 'carol', lastDeliveredMessageId: 10, lastReadMessageId: 10 },
        ],
        'me',
        members,
      ),
      'read',
    );
    assert.equal(
      latestOtherMessageId(
        [
          { id: 25, senderId: 'me' },
          { id: 28, senderId: 'bob' },
          { id: 29, senderId: 'me' },
        ],
        'me',
      ),
      28,
    );

    assert.equal(formatTypingText([]), '');
    assert.equal(formatTypingText([{ displayName: 'Alice' }]), 'Alice is typing…');
    assert.equal(formatTypingText([{ displayName: 'Alice' }, { displayName: 'Bob' }]), 'Alice and Bob are typing…');
    assert.equal(formatTypingText([{ displayName: 'A' }, { displayName: 'B' }, { displayName: 'C' }]), 'A, B and 1 other are typing…');
  });
});

describe('createChatSocket', () => {
  beforeEach(() => {
    localStorage.clear();
  });

  it('gets a new token before connecting when the saved one has run out', async () => {
    const jwt = (exp) => `h.${btoa(JSON.stringify({ exp }))}.s`;
    const fresh = jwt(Math.floor(Date.now() / 1000) + 900);
    localStorage.setItem('circleup.token', jwt(1));
    localStorage.setItem('circleup.refreshToken', 'refresh-1');
    const realFetch = globalThis.fetch;
    globalThis.fetch = async () =>
      new Response(JSON.stringify({ accessToken: fresh, refreshToken: 'refresh-2' }), { status: 200 });
    try {
      createChatSocket({ ClientImpl: FakeStompClient });
      const client = FakeStompClient.lastInstance;
      await client.config.beforeConnect();
      assert.equal(client.connectHeaders.Authorization, `Bearer ${fresh}`);
    } finally {
      globalThis.fetch = realFetch;
    }
  });

  it('tells the server when the tab is hidden or back, and again after reconnecting', () => {
    const page = new EventTarget();
    page.visibilityState = 'visible';
    const show = (state) => {
      page.visibilityState = state;
      page.dispatchEvent(new Event('visibilitychange'));
    };
    const socket = createChatSocket({ token: 'jwt-1', ClientImpl: FakeStompClient, page });
    const client = FakeStompClient.lastInstance;
    const sent = () => client.published.splice(0).map((f) => [f.destination, JSON.parse(f.body).visible]);

    show('hidden'); // not connected yet: nothing to send
    assert.deepEqual(sent(), []);
    client.onConnect();
    assert.deepEqual(sent(), [['/app/presence', false]]);
    show('visible');
    assert.deepEqual(sent(), [['/app/presence', true]]);

    client.onWebSocketClose();
    client.onConnect();
    assert.deepEqual(sent(), []); // on screen is what the server assumes

    socket.disconnect();
    show('hidden');
    assert.deepEqual(sent(), []);
  });

  it('reuses one connection across group switches without duplicate subscriptions or stale leaks', () => {
    const statuses = [];
    const reconnects = [];
    const received = [];
    const socket = createChatSocket({
      token: 'jwt-1',
      ClientImpl: FakeStompClient,
      onStatus: (s) => statuses.push(s),
      onReconnect: (g) => reconnects.push(g),
    });
    const client = FakeStompClient.lastInstance;
    assert.equal(client.connectHeaders.Authorization, 'Bearer jwt-1');

    client.onConnect();
    assert.deepEqual(statuses, ['connecting', 'connected']);

    // Subscribe to group 1
    socket.subscribeGroup('g-1', {
      onMessage: (m) => received.push({ from: 'g1', id: m.id }),
    });
    assert.deepEqual(client.activeDestinations(), [
      '/user/queue/errors',
      '/user/queue/acks',
      '/user/queue/summaries',
      '/topic/groups/g-1',
      '/topic/groups/g-1/typing',
    ]);

    // Re-selecting same group must NOT create duplicate subscriptions
    socket.subscribeGroup('g-1', {
      onMessage: (m) => received.push({ from: 'g1', id: m.id }),
    });
    assert.equal(client.activeDestinations().length, 5);

    // Switching to group 2 unsubscribes group 1 first
    socket.subscribeGroup('g-2', {
      onMessage: (m) => received.push({ from: 'g2', id: m.id }),
    });
    assert.deepEqual(client.activeDestinations(), [
      '/user/queue/errors',
      '/user/queue/acks',
      '/user/queue/summaries',
      '/topic/groups/g-2',
      '/topic/groups/g-2/typing',
    ]);

    // Sending message uses active destination
    socket.sendMessage('g-2', 'Hello group 2');
    assert.deepEqual(client.published, [
      { destination: '/app/groups/g-2/chat.send', body: JSON.stringify({ content: 'Hello group 2' }) },
    ]);

    // Simulate disconnect -> backoff increases -> reconnect catches up active group
    client.onWebSocketClose();
    assert.equal(statuses[statuses.length - 1], 'reconnecting');
    assert.equal(client.reconnectDelay, nextBackoffMs(1));

    client.onConnect();
    assert.deepEqual(reconnects, ['g-2']);
    assert.equal(client.reconnectDelay, nextBackoffMs(0));

    client.emit('/topic/groups/g-2', { id: 99, content: 'hi' });
    assert.deepEqual(received, [{ from: 'g2', id: 99 }]);

    // Clean disconnect on logout
    socket.disconnect();
    assert.equal(client.deactivated, true);
    assert.equal(client.activeDestinations().length, 0);
  });
});
