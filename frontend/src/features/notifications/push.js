// Pop-ups from the browser itself, which arrive even when CircleUp is closed (Web Push).
// This is the browser's side; public/sw.js shows them, and notification-service sends them.

const supported = () =>
  typeof window !== 'undefined' && 'serviceWorker' in navigator && 'PushManager' in window && 'Notification' in window;

async function currentSubscription() {
  if (!supported()) return null;
  const registration = await navigator.serviceWorker.getRegistration();
  return (await registration?.pushManager.getSubscription()) ?? null;
}

/** "on", "off", "denied" (blocked in the browser's settings) or "unsupported". */
export async function pushState() {
  if (!supported()) return 'unsupported';
  if (Notification.permission === 'denied') return 'denied';
  return (await currentSubscription()) ? 'on' : 'off';
}

/** Asks for permission if needed and subscribes. Returns what the server needs, or null if refused. */
export async function subscribeToPush(publicKey) {
  if ((await Notification.requestPermission()) !== 'granted') return null;
  await navigator.serviceWorker.register('/sw.js');
  const { pushManager } = await navigator.serviceWorker.ready;
  // An old one may have been made with another key, which the browser would refuse to mix
  await (await pushManager.getSubscription())?.unsubscribe();
  const subscription = await pushManager.subscribe({ userVisibleOnly: true, applicationServerKey: publicKey });
  return subscription.toJSON();
}

/** This browser's subscription if pop-ups are on, or null. */
export async function existingSubscription() {
  return (await currentSubscription())?.toJSON() ?? null;
}

/** Stops pop-ups in this browser. Returns the address the server can forget, or null if they were off. */
export async function unsubscribeFromPush() {
  const subscription = await currentSubscription();
  if (!subscription) return null;
  await subscription.unsubscribe();
  return subscription.endpoint;
}
