// Pure time-zone conversion helpers shared by PlanEventDialog and unit tests.

/**
 * Converts a naive "YYYY-MM-DDTHH:mm" wall-clock string interpreted in `timeZone`
 * into an exact UTC ISO string (handles DST offsets via Intl.DateTimeFormat).
 */
export function localDateTimeInZoneToUtcIso(localStr, timeZone = 'UTC') {
  const match = /^(\d{4})-(\d{2})-(\d{2})T(\d{2}):(\d{2})$/.exec(String(localStr || '').trim());
  if (!match) return null;
  const [, y, mo, d, h, mi] = match.map(Number);
  const naiveUtcMs = Date.UTC(y, mo - 1, d, h, mi, 0);
  const formatter = new Intl.DateTimeFormat('en-US', {
    timeZone,
    year: 'numeric',
    month: '2-digit',
    day: '2-digit',
    hour: '2-digit',
    minute: '2-digit',
    second: '2-digit',
    hour12: false,
  });
  const getParts = (ms) => {
    const map = {};
    for (const part of formatter.formatToParts(new Date(ms))) {
      map[part.type] = Number(part.value);
    }
    const hour = map.hour === 24 ? 0 : map.hour;
    return Date.UTC(map.year, map.month - 1, map.day, hour, map.minute, map.second || 0);
  };
  const offset1 = getParts(naiveUtcMs) - naiveUtcMs;
  const guess = naiveUtcMs - offset1;
  const offset2 = getParts(guess) - guess;
  return new Date(naiveUtcMs - offset2).toISOString();
}

/**
 * Converts a UTC ISO string into a "YYYY-MM-DDTHH:mm" wall-clock string in `timeZone`
 * for pre-filling `<input type="datetime-local">`.
 */
export function utcIsoToLocalDateTimeInZone(isoStr, timeZone = 'UTC') {
  const ms = Date.parse(isoStr);
  if (Number.isNaN(ms)) return '';
  const formatter = new Intl.DateTimeFormat('en-US', {
    timeZone,
    year: 'numeric',
    month: '2-digit',
    day: '2-digit',
    hour: '2-digit',
    minute: '2-digit',
    hour12: false,
  });
  const map = {};
  for (const part of formatter.formatToParts(new Date(ms))) {
    map[part.type] = part.value;
  }
  const hour = map.hour === '24' ? '00' : map.hour;
  return `${map.year}-${map.month}-${map.day}T${hour}:${map.minute}`;
}
