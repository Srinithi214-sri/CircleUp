import { useCallback, useEffect, useRef, useState } from 'react';
import { useAuthRedirect } from '../groups/hooks.js';
import { getNotifications, markNotificationRead } from './api.js';
import { connectLive, createGroupTopics } from './live.js';

const MAX_SHOWN = 50; // the same as GET /notifications returns

/**
 * Your notifications for the bell: the list from GET /notifications, kept up to date by the live
 * connection. A notification is saved before it's pushed, so if a push is lost (offline for a moment)
 * it still turns up the next time the list loads (on opening the panel, and on reconnecting).
 *
 * onAccessEnded(groupId) runs when you're removed from a circle, so the screen can close it.
 *
 * The same connection also carries the circles' own live updates: subscribeGroup(groupId, onMessage)
 * listens to /topic/groups/{groupId} and returns a function to stop.
 */
export function useNotifications(token, { onAccessEnded }) {
  const onAuthError = useAuthRedirect();
  const [items, setItems] = useState(null);
  const [error, setError] = useState(null);
  const [status, setStatus] = useState('connecting');
  // Created once, before any connection: a circle screen may subscribe before the socket is open
  const [groupTopics] = useState(createGroupTopics);
  const accessEnded = useRef(onAccessEnded);
  accessEnded.current = onAccessEnded;

  const reload = useCallback(async () => {
    setError(null);
    try {
      setItems(await getNotifications(token));
    } catch (err) {
      if (!onAuthError(err)) setError(err);
    }
  }, [token, onAuthError]);

  useEffect(() => {
    reload();
  }, [reload]);

  useEffect(() => {
    let wasLive = false;
  return connectLive(token, {
    groupTopics,
      onStatus: (next) => {
        setStatus(next);
        // Back after a drop: fetch the list once, for anything pushed while we were away
        if (next === 'live' && wasLive) reload();
         if (next !== 'live') wasLive = false;
        if (next === 'live') wasLive = true;
      },
      onUpdate: (message) => {
        if (message.type === 'NOTIFICATION_CREATED' && message.payload?.id) {
          setItems((current) => {
            const list = current ?? [];
            if (list.some((n) => n.id === message.payload.id)) return list;
            return [message.payload, ...list].slice(0, MAX_SHOWN);
          });
        } else if (message.type === 'GROUP_ACCESS_ENDED' && message.payload?.groupId) {
          accessEnded.current?.(message.payload.groupId);
        }
      },
    });
  }, [token, reload, groupTopics]);

  // Shown as read straight away; put back if the server refuses
  const markRead = useCallback(
    async (notification) => {
      if (notification.read) return;
      const setRead = (read) =>
        setItems((current) => current?.map((n) => (n.id === notification.id ? { ...n, read } : n)) ?? current);
      setRead(true);
      try {
        await markNotificationRead(token, notification.id);
      } catch (err) {
        if (!onAuthError(err)) setRead(false);
      }
    },
    [token, onAuthError],
  );

  const unread = items?.filter((n) => !n.read).length ?? 0;
  return { items, error, status, unread, reload, markRead, subscribeGroup: groupTopics.subscribe };
}
