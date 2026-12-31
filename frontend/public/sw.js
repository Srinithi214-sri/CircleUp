// The service worker: the browser runs this in the background when notification-service sends a pop-up,
// even with every CircleUp tab closed. It is served as it is, so it can't import from src/.

self.addEventListener('install', () => self.skipWaiting());
self.addEventListener('activate', (event) => event.waitUntil(self.clients.claim()));

const openTabs = () => self.clients.matchAll({ type: 'window', includeUncontrolled: true });

// Where a notification takes you. Keep it the same as linkFor in src/features/notifications/NotificationsPanel.jsx.
function linkFor({ groupId, type, referenceId, callId }) {
  // An event's call has a callId; a circle's own call has one page per circle
  if (type === 'CALL_STARTED') return callId ? `/calls/${callId}` : `/groups/${groupId}/call`;
  if (type === 'EXPENSE' && referenceId) return `/groups/${groupId}/expenses/${referenceId}`;
  if (type === 'PAYMENT') return `/groups/${groupId}/expenses/payments`;
  return `/groups/${groupId}`;
}

self.addEventListener('push', (event) => {
  const notification = event.data.json(); // the same shape as GET /notifications returns
  const isCall = notification.type === 'CALL_STARTED';
  event.waitUntil(
    openTabs().then((tabs) => {
      // Looking at CircleUp right now: the bell (or in-tab call dialog) is enough
      if (tabs.some((tab) => tab.visibilityState === 'visible')) return undefined;
      if (isCall) {
        const caller = notification.callerName || 'Someone';
        return self.registration.showNotification(`${caller} is calling`, {
          body: 'Tap Join to enter the call.',
          tag: `call-${notification.callId ?? notification.groupId}`,
          renotify: true,
          requireInteraction: true,
          actions: [{ action: 'join', title: 'Join' }],
          data: { link: linkFor(notification) },
        });
      }
      return self.registration.showNotification('CircleUp', {
        body: notification.message,
        tag: notification.id,
        data: { link: linkFor(notification) },
      });
    }),
  );
});

self.addEventListener('notificationclick', (event) => {
  event.notification.close();
  const { link } = event.notification.data;
  event.waitUntil(
    openTabs().then(async ([tab]) => {
      if (!tab) return self.clients.openWindow(link);
      await tab.focus();
      // useNotifications.js opens the page, without reloading the app
      return tab.postMessage({ type: 'OPEN_NOTIFICATION', link });
    }),
  );
});
