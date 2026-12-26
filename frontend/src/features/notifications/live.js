// The live connection to notification-service: a WebSocket to the gateway's /notification/ws route, speaking STOMP.
// See "Connecting from a browser" in notification-service/README.md.
import { Client } from '@stomp/stompjs';
import { API_URL, currentToken } from '../../api.js';

// http://localhost:9080 -> ws://localhost:9080/notification/ws (and https -> wss)
const LIVE_URL = `${API_URL.replace(/^http/, 'ws')}/notification/ws`;

/**
 * Opens the connection and keeps it open: after a network drop or a service restart it reconnects
 * every 5 seconds by itself. Returns a function that closes it for good.
 *
 * onUpdate gets each message for you, e.g. { type: "NOTIFICATION_CREATED", payload: {...} }
 * or { type: "GROUP_ACCESS_ENDED", payload: { groupId } }.
 * onStatus gets "live" when connected and "offline" when not, for showing what's going on.
 */
export function connectLive({ onUpdate, onStatus }) {
  const client = new Client({
    brokerURL: LIVE_URL,
    heartbeatIncoming: 10000,
    heartbeatOutgoing: 10000,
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
      try {
        onUpdate(JSON.parse(message.body));
      } catch {
        // Not JSON: nothing this screen can use
      }
    });
  };

  // Also runs when the token runs out while connected (code 4001). The client reconnects by itself,
  // and beforeConnect gets a new token.
  client.onWebSocketClose = () => onStatus('offline');

  // The token was refused at CONNECT (bad or expired): stop trying for the same reason
  client.onStompError = () => {
    onStatus('offline');
    client.deactivate();
  };

  client.activate();
  return () => client.deactivate();
}
