// The live connection to notification-service: a WebSocket to the gateway's /notification/ws route, speaking STOMP.
// See "Connecting from a browser" in notification-service/README.md.
import { Client, TickerStrategy } from '@stomp/stompjs';
import { API_URL, currentToken } from '../../api.js';

// http://localhost:9080 -> ws://localhost:9080/notification/ws (and https -> wss)
const LIVE_URL = `${API_URL.replace(/^http/, 'ws')}/notification/ws`;

function parse(message) {
  try {
    return JSON.parse(message.body);
  } catch {
    return null; // Not JSON: nothing a screen can use
  }
}

/**
 * The circles screens want live updates for: one /topic/groups/{groupId} subscription per circle,
 * however many screens ask for it. It outlives any single connection: connectLive hands it each
 * client once connected, and it subscribes again to everything still wanted (subscriptions don't
 * survive a dropped connection).
 *
 * subscribe(groupId, onMessage) returns a function that stops onMessage; the STOMP subscription
 * ends when the last listener for that circle goes. onMessage gets e.g. { type, payload }.
 */
export function createGroupTopics() {
  const groups = new Map(); // lowercase groupId -> { listeners: Set, subscription }
  let client = null; // set while connected

  function open(groupId, entry) {
    entry.subscription = client.subscribe(`/topic/groups/${groupId}`, (message) => {
      const update = parse(message);
      if (update) entry.listeners.forEach((listener) => listener(update));
    });
  }

  return {
    connected(next) {
      client = next;
      groups.forEach((entry, groupId) => open(groupId, entry));
    },

    // Only for the client that's attached: an old client closing late must not touch the new one's subscriptions
    disconnected(old) {
      if (old !== client) return;
      client = null;
      groups.forEach((entry) => {
        entry.subscription = null;
      });
    },

    subscribe(groupId, onMessage) {
      // The server only accepts the lowercase form, which is how group-service writes ids
      const id = String(groupId).toLowerCase();
      let entry = groups.get(id);
      if (!entry) {
        entry = { listeners: new Set(), subscription: null };
        groups.set(id, entry);
        if (client?.connected) open(id, entry);
      }
      entry.listeners.add(onMessage);

      let active = true;
      return () => {
        if (!active) return;
        active = false;
        entry.listeners.delete(onMessage);
        if (entry.listeners.size > 0 || groups.get(id) !== entry) return;
        groups.delete(id);
        if (entry.subscription && client?.connected) {
          try {
            entry.subscription.unsubscribe();
          } catch {
            // The connection went at the same moment: the subscription went with it
          }
        }
      };
    },
  };
}

/**
 * Opens the connection and keeps it open: after a network drop or a service restart it reconnects
 * every 5 seconds by itself. Returns a function that closes it for good.
 *
 * onUpdate gets each message for you, e.g. { type: "NOTIFICATION_CREATED", payload: {...} }
 * or { type: "GROUP_ACCESS_ENDED", payload: { groupId } }.
 * onStatus gets "live" when connected and "offline" when not, for showing what's going on.
 * groupTopics (from createGroupTopics) gets this connection, for the circles' own topics.
 */
export function connectLive({ onUpdate, onStatus, groupTopics }) {
  const client = new Client({
    brokerURL: LIVE_URL,
    heartbeatIncoming: 10000,
    heartbeatOutgoing: 10000,
    // Browsers slow down timers in background tabs, which would make the server think we're gone
    heartbeatStrategy: TickerStrategy.Worker,
    reconnectDelay: 5000,
  });

  // Runs before every connect and reconnect, so each one uses a token that still works.
  // The token goes in the STOMP CONNECT frame: a browser can't put headers on a WebSocket.
  client.beforeConnect = async () => {
    try {
      client.connectHeaders = { Authorization: `Bearer ${await currentToken()}` };
    } catch (error) {
      if (error.status === 401) client.deactivate(); // logged out for real: stop trying
    }
  };

  client.onConnect = () => {
    onStatus('live');
    // Subscribe again after every reconnect: subscriptions don't survive a dropped connection
    client.subscribe('/user/queue/updates', (message) => {
      const update = parse(message);
      if (update) onUpdate(update);
    });
    groupTopics?.connected(client);
  };

  // Also runs when the token runs out while connected (code 4001). The client reconnects by itself,
  // and beforeConnect gets a new token.
  client.onWebSocketClose = () => {
    groupTopics?.disconnected(client);
    onStatus('offline');
  };

  // Only a refused token (401) means stop trying. The server also sends an error when it closes a
  // connection it hasn't heard from (a sleeping laptop, say), and then we do want to reconnect.
  client.onStompError = (frame) => {
    onStatus('offline');
    if (parse(frame)?.status === 401) client.deactivate();
  };

  client.activate();
  return () => {
    groupTopics?.disconnected(client);
    client.deactivate();
  };
}
