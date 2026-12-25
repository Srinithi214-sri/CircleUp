// Money, dates and names, shown the same way on every expense screen.

/** ₹1,23,456.50: Indian digit grouping, always two decimals so amounts line up to the cent. */
export function formatMoney(value) {
  return `₹${Math.abs(Number(value)).toLocaleString('en-IN', {
    minimumFractionDigits: 2,
    maximumFractionDigits: 2,
  })}`;
}

const dayFormat = new Intl.DateTimeFormat('en-GB', { weekday: 'short', day: 'numeric', month: 'short' });
const timeFormat = new Intl.DateTimeFormat('en-GB', { hour: '2-digit', minute: '2-digit', hour12: false });

// "Sat 9 Jan"; dates in another year get the year too: "Sat 9 Jan 2027"
function day(date) {
  const text = dayFormat.format(date);
  return date.getFullYear() === new Date().getFullYear() ? text : `${text} ${date.getFullYear()}`;
}

/** "2027-01-09" (a date with no time) to "Sat 9 Jan". Read as a local date, so it never shifts a day. */
export function formatDate(isoDate) {
  if (!isoDate) return 'No date';
  const [y, m, d] = isoDate.split('-').map(Number);
  return day(new Date(y, m - 1, d));
}

/**
 * A createdAt from expense-service, in milliseconds (0 when there is none). It's sent without a time zone
 * ("2026-12-23T21:43:06") and the service runs on UTC, so it's read as UTC, not as the user's local time.
 */
export function utcTime(isoDateTime) {
  if (!isoDateTime) return 0;
  return Date.parse(/[zZ]|[+-]\d\d:?\d\d$/.test(isoDateTime) ? isoDateTime : `${isoDateTime}Z`) || 0;
}

/** "2027-01-09T10:00:00" (UTC) to "Sat 9 Jan, 15:30" in India: the user's own time zone. */
export function formatDateTime(isoDateTime) {
  if (!isoDateTime) return '';
  const date = new Date(utcTime(isoDateTime));
  return `${day(date)}, ${timeFormat.format(date)}`;
}

/** Today as YYYY-MM-DD in the user's own time zone, for the date input. */
export function today() {
  const now = new Date();
  const pad = (n) => String(n).padStart(2, '0');
  return `${now.getFullYear()}-${pad(now.getMonth() + 1)}-${pad(now.getDate())}`;
}

export function initials(name = '') {
  const parts = name.trim().split(/\s+/).filter(Boolean);
  return (parts[0]?.[0] ?? '?').toUpperCase() + (parts[1]?.[0] ?? '').toUpperCase();
}

const MONEY_PATTERN = /^\d+(\.\d{1,2})?$/;

/**
 * "450.5" to 45050, or null when it isn't a plain number with at most two decimals or has more
 * whole digits than allowed. Same limits as the backend's @TwoDecimals: 10 whole digits for
 * amounts, 3 for percentages. Works in whole cents (or hundredths of a percent), so totals are exact.
 */
export function toHundredths(text, maxWholeDigits) {
  const value = String(text ?? '').trim();
  if (!MONEY_PATTERN.test(value)) return null;
  const [whole, fraction = ''] = value.split('.');
  if (whole.replace(/^0+(?=\d)/, '').length > maxWholeDigits) return null;
  return Number(whole) * 100 + Number(fraction.padEnd(2, '0'));
}

/** 45050 to "450.50" */
export function fromHundredths(hundredths) {
  return (hundredths / 100).toFixed(2);
}

export const SPLIT_LABELS = { EQUAL: 'Equally', EXACT: 'By exact amounts', PERCENTAGE: 'By percentage' };
