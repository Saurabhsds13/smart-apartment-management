import { describe, expect, it } from 'vitest';
import {
  type FacilityFormValues,
  EMPTY_FACILITY,
  bookingSchema,
  facilitySchema,
  facilityToForm,
  toFacilityInput,
} from './schemas';
import {
  addMinutesToTime,
  istDateTimeToIso,
  istEndDateTimeToIso,
  minutesSinceMidnight,
  minuteToTime,
  nextDay,
} from './ist';
import { aFacility, aWindow } from './test-fixtures';

const VALID: FacilityFormValues = { ...EMPTY_FACILITY, name: 'Clubhouse' };

function windowErrors(values: Partial<FacilityFormValues>): Record<string, string> {
  const result = facilitySchema.safeParse({ ...VALID, ...values });
  const out: Record<string, string> = {};
  if (!result.success) {
    for (const issue of result.error.issues) {
      out[issue.path.join('.')] ??= issue.message;
    }
  }
  return out;
}

describe('facilitySchema window rules (Req 12.1)', () => {
  it('accepts a valid window', () => {
    expect(windowErrors({})).toEqual({});
  });

  it('accepts a window closing at midnight (24:00)', () => {
    expect(windowErrors({ closeTime: '24:00', maxDurationMinutes: '120' })).toEqual({});
  });

  it('requires the close time to be after the open time', () => {
    expect(windowErrors({ openTime: '22:00', closeTime: '06:00' }).closeTime).toBe(
      'The closing time must be after the opening time.',
    );
  });

  it('rejects a slot under 5 minutes or that does not divide a day', () => {
    expect(windowErrors({ slotMinutes: '4' }).slotMinutes).toBeDefined();
    expect(windowErrors({ slotMinutes: '7' }).slotMinutes).toBeDefined();
    expect(windowErrors({ slotMinutes: '15', minDurationMinutes: '15', maxDurationMinutes: '60' }).slotMinutes).toBeUndefined();
  });

  it('requires durations to be whole multiples of the slot', () => {
    expect(windowErrors({ slotMinutes: '30', minDurationMinutes: '45' }).minDurationMinutes).toBe(
      'The minimum duration must be a whole number of slots.',
    );
    expect(windowErrors({ slotMinutes: '30', maxDurationMinutes: '45' }).maxDurationMinutes).toBe(
      'The maximum duration must be a whole number of slots.',
    );
  });

  it('requires min <= max', () => {
    expect(windowErrors({ minDurationMinutes: '120', maxDurationMinutes: '60' }).maxDurationMinutes).toBe(
      'The maximum duration must not be shorter than the minimum.',
    );
  });

  it('requires the max duration to fit the daily hours', () => {
    // 06:00-07:00 is 60 minutes; a 120-minute max does not fit.
    expect(windowErrors({ openTime: '06:00', closeTime: '07:00', maxDurationMinutes: '120' }).maxDurationMinutes).toBe(
      'The maximum duration must fit within the daily hours.',
    );
  });

  it('bounds the advance days to 0-365', () => {
    expect(windowErrors({ maxAdvanceDays: '0' })).toEqual({});
    expect(windowErrors({ maxAdvanceDays: '365' })).toEqual({});
    expect(windowErrors({ maxAdvanceDays: '366' }).maxAdvanceDays).toBeDefined();
  });

  it('requires a capacity of at least one', () => {
    expect(windowErrors({ capacity: '0' }).capacity).toBe('Allow at least one attendee.');
    expect(windowErrors({ capacity: '' }).capacity).toBe('Enter a whole number.');
  });

  it('requires a non-blank name', () => {
    expect(windowErrors({ name: '' }).name).toBe('Enter a facility name.');
  });
});

describe('toFacilityInput / facilityToForm', () => {
  it('maps form values to the POST/PUT body, sending 24:00 for a midnight close', () => {
    const input = toFacilityInput({ ...EMPTY_FACILITY, closeTime: '24:00', name: '  Pool  ' });
    expect(input.name).toBe('Pool');
    expect(input.bookableWindow.closeTime).toBe('24:00');
    expect(input.capacity).toBe(1);
    expect(input.approvalPolicy).toBe('AUTO');
  });

  it('round-trips an existing facility through the form', () => {
    const f = aFacility({ bookableWindow: aWindow({ closeTime: '24:00' }) });
    const form = facilityToForm(f);
    expect(form.closeTime).toBe('24:00');
    const back = toFacilityInput(form);
    expect(back.bookableWindow).toEqual(f.bookableWindow);
  });
});

describe('IST conversion helpers (Req 23.1)', () => {
  it('builds an ISO offset string with +05:30 for an IST date+time', () => {
    expect(istDateTimeToIso('2025-01-15', '10:00')).toBe('2025-01-15T10:00:00+05:30');
    expect(istDateTimeToIso('2025-01-15', '00:00')).toBe('2025-01-15T00:00:00+05:30');
  });

  it('returns null for a malformed date or time', () => {
    expect(istDateTimeToIso('2025-1-15', '10:00')).toBeNull();
    expect(istDateTimeToIso('2025-01-15', '25:00')).toBeNull();
  });

  it('adds a duration to a start time within the day', () => {
    expect(addMinutesToTime('10:00', 90)).toBe('11:30');
    expect(addMinutesToTime('22:30', 90)).toBe('24:00');
    // Past midnight is forbidden (no overnight bookings).
    expect(addMinutesToTime('23:00', 120)).toBeNull();
  });

  it('rolls 24:00 over to the next day midnight for the end instant', () => {
    expect(istEndDateTimeToIso('2025-01-15', '24:00')).toBe('2025-01-16T00:00:00+05:30');
    expect(istEndDateTimeToIso('2025-01-15', '11:30')).toBe('2025-01-15T11:30:00+05:30');
  });

  it('computes the next calendar day', () => {
    expect(nextDay('2025-01-31')).toBe('2025-02-01');
    expect(nextDay('2024-02-28')).toBe('2024-02-29');
    expect(nextDay('bad')).toBeNull();
  });

  it('parses and formats minutes of day', () => {
    expect(minutesSinceMidnight('06:30')).toBe(390);
    expect(minuteToTime(390)).toBe('06:30');
    expect(minuteToTime(1440)).toBe('24:00');
  });
});

describe('bookingSchema', () => {
  const base = { buildingId: 'b1', flatId: 'f1', date: '2025-01-15', startTime: '10:00', durationMinutes: '60', attendees: '2' };

  it('accepts a complete request', () => {
    expect(bookingSchema.safeParse(base).success).toBe(true);
  });

  it('requires building, flat, date, start time, duration, and attendees', () => {
    const result = bookingSchema.safeParse({ buildingId: '', flatId: '', date: '', startTime: '', durationMinutes: '', attendees: '0' });
    const out: Record<string, string> = {};
    if (!result.success) for (const i of result.error.issues) out[i.path.join('.')] ??= i.message;
    expect(out.buildingId).toBeDefined();
    expect(out.flatId).toBeDefined();
    expect(out.date).toBeDefined();
    expect(out.startTime).toBeDefined();
    expect(out.durationMinutes).toBeDefined();
    expect(out.attendees).toBeDefined();
  });
});
