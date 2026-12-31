// Names, money, dates and roles, shown the same way on every circle screen.

export const lower = (value) => String(value ?? '').toLowerCase();

export function initials(name = '') {
  const parts = name.trim().split(/\s+/).filter(Boolean);
  return (parts[0]?.[0] ?? '?').toUpperCase() + (parts[1]?.[0] ?? '').toUpperCase();
}

export const firstName = (name = '') => name.trim().split(/\s+/)[0] || name;

/**
 * Turns user ids into names for a circle's members.
 * In sentences: "You" for yourself, first names for others. With { full: true }: the full name, for initials.
 */
export function namesIn(members, myId) {
  const names = new Map(members.map((m) => [lower(m.userId), m.name || 'A member']));
  return (userId, { full = false } = {}) => {
    const id = lower(userId);
    const name = names.get(id);
    // Someone who left: group-service no longer knows their name. The empty name gives a "?" avatar.
    if (!name) return full ? '' : 'A former member';
    if (id === myId && !full) return 'You';
    return full ? name : firstName(name);
  };
}

/** ₹18,000 for whole rupees, ₹1,200.50 otherwise. Indian digit grouping. */
export function formatMoney(value) {
  const amount = Math.abs(Number(value));
  const whole = Number.isInteger(amount);
  return `₹${amount.toLocaleString('en-IN', { minimumFractionDigits: whole ? 0 : 2, maximumFractionDigits: 2 })}`;
}

const dayFormat = new Intl.DateTimeFormat('en-GB', { weekday: 'short', day: 'numeric', month: 'short' });
const longDate = new Intl.DateTimeFormat('en-GB', { day: 'numeric', month: 'long', year: 'numeric' });

/** A local calendar day as "YYYY-MM-DD", so items can be grouped by day. */
export function dayKey(date) {
  const pad = (n) => String(n).padStart(2, '0');
  return `${date.getFullYear()}-${pad(date.getMonth() + 1)}-${pad(date.getDate())}`;
}

/** "2027-01-09" (a date with no time) read as that local day, so it never shifts across midnight. */
export function localDate(isoDate) {
  const [y, m, d] = isoDate.split('-').map(Number);
  return new Date(y, m - 1, d);
}

/** The day divider in the thread: "Today", "Yesterday", "Mon 21 Dec", or "Mon 21 Dec 2025" for another year. */
export function dayLabel(key) {
  const now = new Date();
  const yesterday = new Date(now.getFullYear(), now.getMonth(), now.getDate() - 1);
  if (key === dayKey(now)) return 'Today';
  if (key === dayKey(yesterday)) return 'Yesterday';
  const date = localDate(key);
  const text = dayFormat.format(date);
  return date.getFullYear() === now.getFullYear() ? text : `${text} ${date.getFullYear()}`;
}

/** "21 December 2026" */
export const formatLongDate = (date) => longDate.format(date);

export const ROLE_LABELS = { OWNER: 'Owner', ADMIN: 'Admin', MEMBER: 'Member' };

/** "You're the owner" / "You're an admin" / "You're a member", for the circle's header. */
export function yourRoleText(role) {
  if (role === 'OWNER') return 'You’re the owner';
  if (role === 'ADMIN') return 'You’re an admin';
  return 'You’re a member';
}

export const memberCount = (n) => `${n} ${n === 1 ? 'member' : 'members'}`;

/**
 * Where the dots sit on a circle's ring: one per member, up to 8, starting at the top.
 * It's the same small picture as in the design: the circle is literally drawn as people around a ring.
 */
export function ringDots(count, { size = 40, radius = 14 } = {}) {
  const shown = Math.min(Math.max(count, 0), 8);
  const centre = size / 2;
  return Array.from({ length: shown }, (_, i) => {
    const angle = -Math.PI / 2 + (i * 2 * Math.PI) / 8;
    return { x: +(centre + radius * Math.cos(angle)).toFixed(2), y: +(centre + radius * Math.sin(angle)).toFixed(2) };
  });
}
