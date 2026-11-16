import { z } from 'zod';
import type { ApprovalPolicy, BookableWindow, FacilityInput } from './api';
import { MINUTES_PER_DAY, minutesSinceMidnight } from './ist';

export const NAME_MAX = 100;
export const MAX_CAPACITY = 10_000;
export const MAX_ADVANCE_DAYS = 365;
export const MIN_SLOT_MINUTES = 5;

const TIME_RE = /^([01]\d|2[0-3]):[0-5]\d$/;
const APPROVAL_POLICIES = ['AUTO', 'STAFF_APPROVAL'] as const;

/**
 * The raw facility form. Numbers are strings because they come from text/number inputs;
 * the refinement parses and checks them, mirroring the server BookableWindow rules exactly
 * (Req 12.1): open < close (or close at midnight), slot >= 5 and divides a day, durations
 * whole slots with min <= max <= daily hours, advance 0-365 (Req 12.6).
 */
export const facilityFields = z.object({
  name: z.string().trim().min(1, 'Enter a facility name.').max(NAME_MAX, 'Use 100 characters or fewer.'),
  approvalPolicy: z.enum(APPROVAL_POLICIES, {
    errorMap: () => ({ message: 'Choose how bookings are confirmed.' }),
  }),
  capacity: z.string().trim(),
  openTime: z.string().trim(),
  closeTime: z.string().trim(),
  maxAdvanceDays: z.string().trim(),
  minDurationMinutes: z.string().trim(),
  maxDurationMinutes: z.string().trim(),
  slotMinutes: z.string().trim(),
  active: z.boolean(),
});

export type FacilityFormValues = z.infer<typeof facilityFields>;

/** Closing minute of day, where "00:00"/"24:00" counts as the end of the day (1440). */
function closeMinuteOfDay(close: string): number | null {
  if (close === '24:00' || close === '00:00') {
    return MINUTES_PER_DAY;
  }
  return minutesSinceMidnight(close);
}

/** Parse a non-negative integer string, or null when it is blank/not an integer. */
function parseIntField(raw: string): number | null {
  if (raw === '' || !/^\d+$/.test(raw)) {
    return null;
  }
  return Number(raw);
}

function checkFacility(v: FacilityFormValues, ctx: z.RefinementCtx): void {
  const add = (path: string, message: string): void =>
    ctx.addIssue({ code: z.ZodIssueCode.custom, path: [path], message });

  const capacity = parseIntField(v.capacity);
  if (capacity === null) add('capacity', 'Enter a whole number.');
  else if (capacity < 1) add('capacity', 'Allow at least one attendee.');
  else if (capacity > MAX_CAPACITY) add('capacity', `Capacity must be ${MAX_CAPACITY.toLocaleString('en-IN')} or fewer.`);

  const openValid = TIME_RE.test(v.openTime);
  const closeIsMidnight = v.closeTime === '24:00' || v.closeTime === '00:00';
  const closeValid = TIME_RE.test(v.closeTime) || closeIsMidnight;
  if (!openValid) add('openTime', 'Choose an opening time.');
  if (!closeValid) add('closeTime', 'Choose a closing time.');

  let windowMinutes: number | null = null;
  if (openValid && closeValid) {
    const open = minutesSinceMidnight(v.openTime)!;
    const close = closeMinuteOfDay(v.closeTime)!;
    windowMinutes = close - open;
    if (windowMinutes <= 0) add('closeTime', 'The closing time must be after the opening time.');
  }

  const advance = parseIntField(v.maxAdvanceDays);
  if (advance === null) add('maxAdvanceDays', 'Enter a whole number of days.');
  else if (advance > MAX_ADVANCE_DAYS) add('maxAdvanceDays', `Allow between 0 and ${MAX_ADVANCE_DAYS} days.`);

  const slot = parseIntField(v.slotMinutes);
  const slotValid = slot !== null && slot >= MIN_SLOT_MINUTES && slot <= MINUTES_PER_DAY && MINUTES_PER_DAY % slot === 0;
  if (!slotValid) {
    add('slotMinutes', `The slot must be at least ${MIN_SLOT_MINUTES} minutes and divide a day evenly (e.g. 15, 30, 60).`);
  }

  const min = parseIntField(v.minDurationMinutes);
  const max = parseIntField(v.maxDurationMinutes);
  if (min === null || min < 1 || min > MINUTES_PER_DAY) add('minDurationMinutes', 'Enter a duration between 1 and 1440 minutes.');
  else if (slotValid && min % slot! !== 0) add('minDurationMinutes', 'The minimum duration must be a whole number of slots.');

  if (max === null || max < 1 || max > MINUTES_PER_DAY) add('maxDurationMinutes', 'Enter a duration between 1 and 1440 minutes.');
  else if (slotValid && max % slot! !== 0) add('maxDurationMinutes', 'The maximum duration must be a whole number of slots.');
  else if (min !== null && max < min) add('maxDurationMinutes', 'The maximum duration must not be shorter than the minimum.');
  else if (windowMinutes !== null && windowMinutes > 0 && max > windowMinutes) {
    add('maxDurationMinutes', 'The maximum duration must fit within the daily hours.');
  }
}

export const facilitySchema = facilityFields.superRefine(checkFacility);

/** Maps validated form values to the POST/PUT body. "00:00" close is sent as "24:00" (midnight). */
export function toFacilityInput(v: FacilityFormValues): FacilityInput {
  const bookableWindow: BookableWindow = {
    openTime: v.openTime,
    closeTime: v.closeTime === '00:00' ? '24:00' : v.closeTime,
    maxAdvanceDays: Number(v.maxAdvanceDays),
    minDurationMinutes: Number(v.minDurationMinutes),
    maxDurationMinutes: Number(v.maxDurationMinutes),
    slotMinutes: Number(v.slotMinutes),
  };
  return {
    name: v.name.trim(),
    approvalPolicy: v.approvalPolicy as ApprovalPolicy,
    capacity: Number(v.capacity),
    bookableWindow,
  };
}

/** Default values for the "Add facility" form: sensible, server-valid starting rules. */
export const EMPTY_FACILITY: FacilityFormValues = {
  name: '',
  approvalPolicy: 'AUTO',
  capacity: '1',
  openTime: '06:00',
  closeTime: '22:00',
  maxAdvanceDays: '30',
  minDurationMinutes: '30',
  maxDurationMinutes: '120',
  slotMinutes: '30',
  active: true,
};

/** Populate the edit form from an existing facility. "24:00" close is shown as "24:00". */
export function facilityToForm(f: {
  name: string;
  approvalPolicy: ApprovalPolicy;
  capacity: number;
  bookableWindow: BookableWindow;
  active: boolean;
}): FacilityFormValues {
  const w = f.bookableWindow;
  return {
    name: f.name,
    approvalPolicy: f.approvalPolicy,
    capacity: String(f.capacity),
    openTime: w.openTime,
    closeTime: w.closeTime === '00:00' ? '24:00' : w.closeTime,
    maxAdvanceDays: String(w.maxAdvanceDays),
    minDurationMinutes: String(w.minDurationMinutes),
    maxDurationMinutes: String(w.maxDurationMinutes),
    slotMinutes: String(w.slotMinutes),
    active: f.active,
  };
}

/**
 * The booking request form. Date is "yyyy-MM-dd" (IST), startTime "HH:mm", duration in minutes
 * (a slot multiple chosen from a select). The server stays authoritative and re-checks the
 * window; this only catches the obvious empties so the user is not surprised by a round trip.
 */
export const bookingFields = z.object({
  buildingId: z.string(),
  flatId: z.string(),
  date: z.string().trim(),
  startTime: z.string().trim(),
  durationMinutes: z.string().trim(),
  attendees: z.string().trim(),
});

export type BookingFormValues = z.infer<typeof bookingFields>;

const DATE_RE = /^\d{4}-\d{2}-\d{2}$/;

function checkBooking(v: BookingFormValues, ctx: z.RefinementCtx): void {
  const add = (path: string, message: string): void =>
    ctx.addIssue({ code: z.ZodIssueCode.custom, path: [path], message });

  if (!v.buildingId) add('buildingId', 'Choose a building.');
  if (!v.flatId) add('flatId', 'Choose a flat.');
  if (!DATE_RE.test(v.date)) add('date', 'Choose a date.');
  if (!TIME_RE.test(v.startTime)) add('startTime', 'Choose a start time.');

  const duration = parseIntField(v.durationMinutes);
  if (duration === null || duration <= 0) add('durationMinutes', 'Choose how long the booking should run.');

  const attendees = parseIntField(v.attendees);
  if (attendees === null || attendees < 1) add('attendees', 'Enter at least one attendee.');
}

export const bookingSchema = bookingFields.superRefine(checkBooking);

export const EMPTY_BOOKING: BookingFormValues = {
  buildingId: '',
  flatId: '',
  date: '',
  startTime: '',
  durationMinutes: '',
  attendees: '1',
};
