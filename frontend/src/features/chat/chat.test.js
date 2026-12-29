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
  applyPollUpdate,
  latestPreviewText,
  mergeMessages,
  unreadChatNotificationsForGroup,
  unreadCountByGroup,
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
  });

  it('formats sidebar message previews', () => {
    assert.equal(latestPreviewText({ senderId: 'me', senderUsername: 'Alice', content: 'hi   there' }, 'ME'), 'You: hi there');
    assert.equal(latestPreviewText({ senderId: 'other', senderUsername: 'Bob', content: 'hey' }, 'me'), 'Bob: hey');
    assert.equal(latestPreviewText({ messageType: 'EVENT_POLL', poll: { title: 'Dinner' } }, 'me'), 'Event: Dinner');
    assert.equal(latestPreviewText({ messageType: 'EVENT_ACTIVITY', metadata: { title: 'Trek' } }, 'me'), 'Event: Trek');
    assert.equal(latestPreviewText({ messageType: 'EXPENSE_ACTIVITY', metadata: { title: 'Cricket' } }, 'me'), 'Expense: Cricket');
    assert.equal(latestPreviewText({ messageType: 'SETTLEMENT_ACTIVITY', content: 'Ajay settled up with Rahul.' }, 'me'), 'Ajay settled up with Rahul.');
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
      '/topic/groups/g-1',
    ]);

    // Re-selecting same group must NOT create duplicate subscriptions
    socket.subscribeGroup('g-1', {
      onMessage: (m) => received.push({ from: 'g1', id: m.id }),
    });
    assert.equal(client.activeDestinations().length, 2);

    // Switching to group 2 unsubscribes group 1 first
    socket.subscribeGroup('g-2', {
      onMessage: (m) => received.push({ from: 'g2', id: m.id }),
    });
    assert.deepEqual(client.activeDestinations(), [
      '/user/queue/errors',
      '/topic/groups/g-2',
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
