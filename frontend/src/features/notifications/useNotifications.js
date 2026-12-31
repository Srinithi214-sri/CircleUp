import { useCallback, useEffect, useRef, useState } from 'react';
import { useNavigate } from 'react-router';
import { lower } from '../groups/format.js';
import { useAuthRedirect } from '../groups/hooks.js';
import {
  getNotifications,
  getPreferences,
  markAllNotificationsRead,
  markGroupNotificationsRead,
  markNotificationRead,
  savePushSubscription,
  setDisabledTypes,
  setGroupMuted,
} from './api.js';
import { connectLive, createGroupTopics } from './live.js';
import { existingSubscription } from './push.js';

const MAX_SHOWN = 50; // the same as GET /notifications returns

/**
 * Your notifications for the bell: the list from GET /notifications, kept up to date by the live
 * connection. A notification is saved before it's pushed, so if a push is lost (offline for a moment)
 * it still turns up the next time the list loads (on opening the panel, and on reconnecting).
 *
 * onAccessEnded(groupId) runs when you're removed from a circle, so the screen can close it.
 * onGroupChanged() runs when someone else changes one of your circles (its members, name or owner).
 *
 * The same connection also carries the circles' own live updates: subscribeGroup(groupId, onMessage)
 * listens to /topic/groups/{groupId} and returns a function to stop.
 */
export function useNotifications(token, { onAccessEnded, onGroupChanged }) {
  const onAuthError = useAuthRedirect();
  const navigate = useNavigate();
  const [items, setItems] = useState(null);
  const [preferences, setPreferences] = useState(null); // { disabledTypes, mutedGroupIds }
  const [error, setError] = useState(null);
  const [status, setStatus] = useState('connecting');
  // Created once, before any connection: a circle screen may subscribe before the socket is open
  const [groupTopics] = useState(createGroupTopics);
  const accessEnded = useRef(onAccessEnded);
  accessEnded.current = onAccessEnded;
  const groupChanged = useRef(onGroupChanged);
  groupChanged.current = onGroupChanged;
  const isMuted = (groupId) => Boolean(preferences?.mutedGroupIds.includes(lower(groupId)));

  const reload = useCallback(async () => {
    setError(null);
    // On its own: if the settings can't load, the list still should
    getPreferences(token).then(setPreferences, () => {});
    try {
      const serverItems = (await getNotifications(token)).filter((n) => n?.type !== 'CHAT');
      setItems(serverItems);
    } catch (err) {
      if (!onAuthError(err)) setError(err);
    }
  }, [token, onAuthError]);

  useEffect(() => {
    reload();
  }, [reload]);

  useEffect(() => {
    let wasLive = false;
    return connectLive({
      groupTopics,
      onStatus: (next) => {
        setStatus(next);
        // Back after a drop: fetch the list once, for anything pushed while we were away
        if (next === 'live' && wasLive) reload();
        if (next === 'live') wasLive = true;
      },
      onUpdate: (message) => {
        if (message.type === 'NOTIFICATION_CREATED' && message.payload?.id) {
          if (message.payload.type === 'CHAT') return;
          setItems((current) => {
            const list = current ?? [];
            if (list.some((n) => n.id === message.payload.id)) return list;
            return [message.payload, ...list].slice(0, MAX_SHOWN);
          });
          if (message.payload.type === 'GROUP') groupChanged.current?.();
        } else if (message.type === 'GROUP_ACCESS_ENDED' && message.payload?.groupId) {
          accessEnded.current?.(message.payload.groupId);
        }
      },
    });
  }, [token, reload, groupTopics]);

  // Pop-ups are on in this browser: make sure they go to whoever is logged in now
  useEffect(() => {
    existingSubscription()
      .then((subscription) => subscription && savePushSubscription(token, subscription))
      .catch(() => {}); // the bell works without them
  }, [token]);

  // Clicking a pop-up while CircleUp is open: public/sw.js asks this tab to show it
  useEffect(() => {
    const worker = navigator.serviceWorker;
    const onMessage = ({ data }) => {
      if (data?.type === 'OPEN_NOTIFICATION') navigate(data.link);
    };
    worker?.addEventListener('message', onMessage);
    return () => worker?.removeEventListener('message', onMessage);
  }, [navigate]);

  // Shown as read straight away; put back if the server refuses
  const markRead = useCallback(
    async (notification) => {
      if (notification.read) return;
      const setRead = (read) =>
        setItems((current) => current?.map((n) => (n.id === notification.id ? { ...n, read } : n)) ?? current);
      setRead(true);
      if (notification._local) return;
      try {
        await markNotificationRead(token, notification.id);
      } catch (err) {
        if (!onAuthError(err)) setRead(false);
      }
    },
    [token, onAuthError],
  );

  // Everything about one circle, in one request. ids: the unread ones on screen, put back if the server refuses.
  const markGroupRead = useCallback(
    async (groupId, ids) => {
      const changed = new Set(ids);
      const setRead = (read) =>
        setItems((current) => current?.map((n) => (changed.has(n.id) ? { ...n, read } : n)) ?? current);
      setRead(true);
      try {
        await markGroupNotificationsRead(token, groupId);
      } catch (err) {
        if (!onAuthError(err)) setRead(false);
      }
    },
    [token, onAuthError],
  );

  // These three throw when the server refuses, so the button that called them can say so
  const markAllRead = async () => {
    await markAllNotificationsRead(token);
    setItems((current) => current?.map((n) => ({ ...n, read: true })) ?? current);
  };

  const setTypeEnabled = async (type, enabled) => {
    const others = preferences.disabledTypes.filter((t) => t !== type);
    setPreferences(await setDisabledTypes(token, enabled ? others : [...others, type]));
  };

  const setMuted = async (groupId, muted) => {
    await setGroupMuted(token, groupId, muted);
    setPreferences((current) => {
      const others = current.mutedGroupIds.filter((id) => id !== lower(groupId));
      return { ...current, mutedGroupIds: muted ? [...others, lower(groupId)] : others };
    });
  };

  // The bell's number: muted circles and CHAT messages don't count (chat unread lives on group rows).
  const unread = items?.filter((n) => !n.read && n.type !== 'CHAT' && !isMuted(n.groupId)).length ?? 0;
  return {
    items, error, status, unread, reload, markRead, markGroupRead, markAllRead,
    preferences, isMuted, setTypeEnabled, setMuted,
    subscribeGroup: groupTopics.subscribe,
  };
}
