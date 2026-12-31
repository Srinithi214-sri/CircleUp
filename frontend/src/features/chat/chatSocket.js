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

export function createChatSocket({
  token,
  brokerURL = CHAT_WS_URL,
  ClientImpl = Client,
  page = globalThis.document,
  onStatus,
  onReconnect,
  onSummary,
  onError,
} = {}) {
  let activeGroupId = null;
  let handlers = null;
  let summaryListener = onSummary ?? null;
  let messageSub = null;
  let typingSub = null;
  let errorSub = null;
  let ackSub = null;
  let summarySub = null;
  let connected = false;
  let hasConnectedOnce = false;
  let disposed = false;
  let reconnectAttempt = 0;

  const client = new ClientImpl({
    brokerURL,
    heartbeatIncoming: 10000,
    heartbeatOutgoing: 10000,
    heartbeatStrategy: TickerStrategy.Worker,
    reconnectDelay: INITIAL_BACKOFF_MS,
    beforeConnect: () => {
      client.reconnectDelay = nextBackoffMs(reconnectAttempt);
      const useToken = (value) => {
        client.connectHeaders = value ? { Authorization: `Bearer ${value}` } : {};
      };
      const saved = getAccessToken() || token;
      if (!saved || !isExpired(saved)) {
        useToken(saved);
        return undefined;
      }
      return currentToken().then(useToken, (error) => {
        if (error.status !== 401) return;
        client.deactivate();
        onStatus?.('offline');
      });
    },
  });

  function safeUnsub(sub) {
    if (!sub) return null;
    try {
      sub.unsubscribe();
    } catch {
      // Socket may already be closing
    }
    return null;
  }

  function clearGroupSubscriptions() {
    messageSub = safeUnsub(messageSub);
    typingSub = safeUnsub(typingSub);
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

    typingSub = client.subscribe(`/topic/groups/${targetId}/typing`, (frame) => {
      if (disposed || normalizeId(activeGroupId) !== targetKey) return;
      try {
        const payload = JSON.parse(frame.body);
        handlers?.onTyping?.(payload, targetId);
      } catch {
        // Ignore malformed frame
      }
    });
  }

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
    if (page?.visibilityState === 'hidden') reportVisibility();

    errorSub = safeUnsub(errorSub);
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

    ackSub = safeUnsub(ackSub);
    ackSub = client.subscribe('/user/queue/acks', (frame) => {
      if (disposed) return;
      try {
        const parsed = JSON.parse(frame.body);
        handlers?.onAck?.(parsed);
      } catch {
        // Ignore malformed ack
      }
    });

    summarySub = safeUnsub(summarySub);
    summarySub = client.subscribe('/user/queue/summaries', (frame) => {
      if (disposed) return;
      try {
        const parsed = JSON.parse(frame.body);
        summaryListener?.(parsed);
      } catch {
        // Ignore malformed summary event
      }
    });

    clearGroupSubscriptions();
    if (activeGroupId) {
      attachGroupSubscriptions(activeGroupId);
    }
    if (reconnected) onReconnect?.(activeGroupId);
  };

  client.onWebSocketClose = () => {
    connected = false;
    clearGroupSubscriptions();
    errorSub = safeUnsub(errorSub);
    ackSub = safeUnsub(ackSub);
    summarySub = safeUnsub(summarySub);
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
    subscribeGroup(groupId, nextHandlers) {
      if (disposed) return;
      const nextKey = groupId ? normalizeId(groupId) : null;
      const prevKey = activeGroupId ? normalizeId(activeGroupId) : null;
      handlers = nextHandlers ?? null;

      if (nextKey === prevKey) {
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

    sendMessage(groupId, content, options = {}) {
      if (!connected || !groupId || disposed) {
        throw new Error('Not connected to chat');
      }
      const payload = { content };
      if (options.replyToMessageId != null) payload.replyToMessageId = options.replyToMessageId;
      if (options.clientMessageId) payload.clientMessageId = options.clientMessageId;
      if (options.attachmentIds?.length) payload.attachmentIds = options.attachmentIds;
      client.publish({
        destination: `/app/groups/${groupId}/chat.send`,
        body: JSON.stringify(payload),
      });
    },

    sendTyping(groupId, typing) {
      if (!connected || !groupId || disposed) return;
      client.publish({
        destination: `/app/groups/${groupId}/typing`,
        body: JSON.stringify({ typing: Boolean(typing) }),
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

    setSummaryListener(fn) {
      summaryListener = fn ?? null;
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
      errorSub = safeUnsub(errorSub);
      ackSub = safeUnsub(ackSub);
      summarySub = safeUnsub(summarySub);
      summaryListener = null;
      activeGroupId = null;
      handlers = null;
      client.deactivate();
    },
  };
}
