/**
 * IST (Asia/Kolkata) time helpers for booking requests.
 *
 * The business zone for every booking wall-clock rule is Asia/Kolkata — a fixed +05:30
 * offset with no daylight saving (Req 23.1). We deliberately do NOT use the browser's
 * local zone: a resident booking from another timezone must still pick an IST time, and
 * the server evaluates the window in IST. So we attach the fixed +05:30 offset ourselves.
 */

/** Fixed IST offset string appended to a local IST date+time to form an ISO offset datetime. */
export const IST_OFFSET = '+05:30';

/** Minutes in a day; slot counts are derived against this. */
export const MINUTES_PER_DAY = 24 * 60;

const DATE_RE = /^\d{4}-\d{2}-\d{2}$/;
const TIME_RE = /^([01]\d|2[0-3]):[0-5]\d$/;

/**
 * Combine an IST calendar date ("yyyy-MM-dd") and wall-clock time ("HH:mm") into an ISO
 * offset datetime in IST, e.g. ("2025-01-15", "10:00") -> "2025-01-15T10:00:00+05:30".
 * Returns null when either part is malformed, so callers can map it to a field error.
 */
export function istDateTimeToIso(date: string, time: string): string | null {
  if (!DATE_RE.test(date) || !TIME_RE.test(time)) {
    return null;
  }
  return `${date}T${time}:00${IST_OFFSET}`;
}

/** Minutes since midnight for an "HH:mm" string (e.g. "06:30" -> 390), or null if malformed. */
export function minutesSinceMidnight(time: string): number | null {
  if (!TIME_RE.test(time)) {
    return null;
  }
  const parts = time.split(':');
  return Number(parts[0]) * 60 + Number(parts[1]);
}

/** "HH:mm" for a minute-of-day (0..1440). 1440 maps to "24:00" (used for help text only). */
export function minuteToTime(minutes: number): string {
  if (minutes >= MINUTES_PER_DAY) {
    return '24:00';
  }
  const h = Math.floor(minutes / 60);
  const m = minutes % 60;
  return `${String(h).padStart(2, '0')}:${String(m).padStart(2, '0')}`;
}

/**
 * The end time ("HH:mm") that is `durationMinutes` after `startTime` on the same IST day.
 * Returns "24:00" when it lands exactly on the next midnight, or null if it would spill past
 * midnight (the window forbids overnight bookings) or either input is bad.
 */
export function addMinutesToTime(startTime: string, durationMinutes: number): string | null {
  const start = minutesSinceMidnight(startTime);
  if (start === null || !Number.isInteger(durationMinutes) || durationMinutes <= 0) {
    return null;
  }
  const end = start + durationMinutes;
  if (end > MINUTES_PER_DAY) {
    return null;
  }
  if (end === MINUTES_PER_DAY) {
    return '24:00';
  }
  return minuteToTime(end);
}

/**
 * Convert an IST date + end-of-day time, where "24:00" means the next day's midnight, into an
 * ISO offset datetime. Handles the "24:00" roll-over so the end instant is correct.
 */
export function istEndDateTimeToIso(date: string, endTime: string): string | null {
  if (!DATE_RE.test(date)) {
    return null;
  }
  if (endTime === '24:00') {
    const next = nextDay(date);
    return next ? `${next}T00:00:00${IST_OFFSET}` : null;
  }
  return istDateTimeToIso(date, endTime);
}

/** The calendar day after an IST "yyyy-MM-dd" date, or null if the date is malformed. */
export function nextDay(date: string): string | null {
  if (!DATE_RE.test(date)) {
    return null;
  }
  const parts = date.split('-');
  const y = Number(parts[0]);
  const m = Number(parts[1]);
  const d = Number(parts[2]);
  const dt = new Date(Date.UTC(y, m - 1, d));
  if (dt.getUTCFullYear() !== y || dt.getUTCMonth() !== m - 1 || dt.getUTCDate() !== d) {
    return null;
  }
  dt.setUTCDate(dt.getUTCDate() + 1);
  const yy = dt.getUTCFullYear();
  const mm = String(dt.getUTCMonth() + 1).padStart(2, '0');
  const dd = String(dt.getUTCDate()).padStart(2, '0');
  return `${yy}-${mm}-${dd}`;
}
