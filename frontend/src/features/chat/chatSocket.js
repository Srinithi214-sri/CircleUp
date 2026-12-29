// Single shared STOMP client for chat-service (/chat/ws).
// Reused across group switches: dynamically unsubscribes the previous group before subscribing to the next.
import { Client, TickerStrategy } from '@stomp/stompjs';
import { API_URL, currentToken } from '../../api.js';
import { isExpired } from '../../auth.js';
import { getAccessToken } from '../../tokenStorage.js';
import { normalizeId } from './chatUtils.js';

export const CHAT_WS_URL = `${API_URL.replace(/^http/, 'ws')}/chat/ws`;

const INITIAL_BACKOFF_MS = 1000;
const MAX_BACKOFF_MS = 15000;

export function nextBackoffMs(attempt) {
  return Math.min(INITIAL_BACKOFF_MS * 2 ** Math.max(0, attempt), MAX_BACKOFF_MS);
}

/**
 * Creates a managed single WebSocket/STOMP connection for group chat.
 *
 * Options:
 * - token: initial access token fallback if storage is empty (e.g. tests)
 * - brokerURL: WebSocket URL (defaults to APISIX /chat/ws)
 * - ClientImpl: injectable STOMP Client constructor for tests
 * - page: the document whose visibility is reported to the server (tests pass a fake)
 * - onStatus(status): "connecting" | "connected" | "reconnecting" | "offline" | "error"
 * - onReconnect(groupId): called when reconnected while a group is selected so UI catches up missed messages
 * - onError(message): called for server STOMP errors
 */
export function createChatSocket({
  token,
  brokerURL = CHAT_WS_URL,
  ClientImpl = Client,
  page = globalThis.document,
  onStatus,
  onReconnect,
  onError,
} = {}) {
  let activeGroupId = null;
  let handlers = null;
  let messageSub = null;
  let errorSub = null;
  let connected = false;
  let hasConnectedOnce = false;
  let disposed = false;
  let reconnectAttempt = 0;

  const client = new ClientImpl({
    brokerURL,
    heartbeatIncoming: 10000,
    heartbeatOutgoing: 10000,
    // Browsers slow down timers in background tabs, which would make the server think we're gone
    heartbeatStrategy: TickerStrategy.Worker,
    reconnectDelay: INITIAL_BACKOFF_MS,
    beforeConnect: () => {
      // Backoff grows across consecutive failed connects and resets once connected.
      client.reconnectDelay = nextBackoffMs(reconnectAttempt);
      const useToken = (value) => {
        client.connectHeaders = value ? { Authorization: `Bearer ${value}` } : {};
      };
      const saved = getAccessToken() || token;
      if (!saved || !isExpired(saved)) {
        useToken(saved);
        return undefined;
      }
      // Run out: get a new one first, or the server refuses every attempt
      return currentToken().then(useToken, (error) => {
        if (error.status !== 401) return;
        client.deactivate(); // logged out for real: stop trying
        onStatus?.('offline');
      });
    },
  });

  function clearGroupSubscriptions() {
    if (messageSub) {
      try {
        messageSub.unsubscribe();
      } catch {
        // Socket may already be closing
      }
      messageSub = null;
    }
  }

  function attachGroupSubscriptions(groupId) {
    if (!connected || !groupId || disposed) return;
    const targetId = groupId;
    const targetKey = normalizeId(targetId);

    messageSub = client.subscribe(`/topic/groups/${targetId}`, (frame) => {
      if (disposed || normalizeId(activeGroupId) !== targetKey) return;
      try {
        const payload = JSON.parse(frame.body);
        handlers?.onMessage?.(payload, targetId);
      } catch {
        // Ignore malformed frame
      }
    });
  }

  // While this tab is hidden we aren't reading, so the server should notify us of messages in the open circle too
  function reportVisibility() {
    if (!connected || disposed) return;
    client.publish({
      destination: '/app/presence',
      body: JSON.stringify({ visible: page.visibilityState !== 'hidden' }),
    });
  }
  page?.addEventListener('visibilitychange', reportVisibility);

  client.onConnect = () => {
    if (disposed) return;
    const reconnected = hasConnectedOnce;
    connected = true;
    hasConnectedOnce = true;
    reconnectAttempt = 0;
    client.reconnectDelay = INITIAL_BACKOFF_MS;
    onStatus?.('connected');
    // The server takes a new connection to be on screen
    if (page?.visibilityState === 'hidden') reportVisibility();

    if (errorSub) {
      try {
        errorSub.unsubscribe();
      } catch {
        // Ignore
      }
    }
    errorSub = client.subscribe('/user/queue/errors', (frame) => {
      if (disposed) return;
      let detail = 'The chat request could not be completed';
      try {
        const parsed = JSON.parse(frame.body);
        detail = parsed.detail || parsed.message || detail;
      } catch {
        if (frame.body) detail = frame.body;
      }
      handlers?.onError?.(detail);
      onError?.(detail);
    });

    clearGroupSubscriptions();
    if (activeGroupId) {
      attachGroupSubscriptions(activeGroupId);
      if (reconnected) onReconnect?.(activeGroupId);
    }
  };

  client.onWebSocketClose = () => {
    connected = false;
    clearGroupSubscriptions();
    if (errorSub) {
      try {
        errorSub.unsubscribe();
      } catch {
        // Socket may already be closing
      }
      errorSub = null;
    }
    if (disposed) {
      onStatus?.('offline');
      return;
    }
    reconnectAttempt += 1;
    client.reconnectDelay = nextBackoffMs(reconnectAttempt);
    onStatus?.('reconnecting');
  };

  client.onStompError = (frame) => {
    const message = frame?.headers?.message || 'Chat connection error';
    onError?.(message);
    onStatus?.('error');
  };

  client.onWebSocketError = () => {
    if (!disposed) onStatus?.('reconnecting');
  };

  onStatus?.('connecting');
  client.activate();

  return {
    /** Switches subscription to groupId, unsubscribing the previous group first (no duplicates). */
    subscribeGroup(groupId, nextHandlers) {
      if (disposed) return;
      const nextKey = groupId ? normalizeId(groupId) : null;
      const prevKey = activeGroupId ? normalizeId(activeGroupId) : null;
      handlers = nextHandlers ?? null;

      if (nextKey === prevKey) {
        // Already subscribed to this exact group; handlers updated without duplicating subscriptions.
        return;
      }

      clearGroupSubscriptions();
      activeGroupId = groupId || null;
      if (activeGroupId && connected) {
        attachGroupSubscriptions(activeGroupId);
      }
    },

    unsubscribeGroup() {
      clearGroupSubscriptions();
      activeGroupId = null;
      handlers = null;
    },

    sendMessage(groupId, content) {
      if (!connected || !groupId || disposed) {
        throw new Error('Not connected to chat');
      }
      client.publish({
        destination: `/app/groups/${groupId}/chat.send`,
        body: JSON.stringify({ content }),
      });
    },

    votePoll(groupId, eventId, vote) {
      if (!connected || !groupId || !eventId || disposed) {
        throw new Error('Not connected to chat');
      }
      client.publish({
        destination: `/app/groups/${groupId}/polls/${eventId}/vote`,
        body: JSON.stringify({ vote }),
      });
    },

    isConnected() {
      return connected;
    },

    disconnect() {
      if (disposed) return;
      disposed = true;
      connected = false;
      page?.removeEventListener('visibilitychange', reportVisibility);
      clearGroupSubscriptions();
      if (errorSub) {
        try {
          errorSub.unsubscribe();
        } catch {
          // Ignore
        }
        errorSub = null;
      }
      activeGroupId = null;
      handlers = null;
      client.deactivate();
    },
  };
}
