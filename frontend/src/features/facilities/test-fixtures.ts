import type { Booking, BookableWindow, Facility } from './api';

export const society = { id: 's1', name: 'Green Acres' };

export const FLAT_ID = '3f2b8c1e-9a4d-4e57-b6a1-0c2d3e4f5a6b';

export function aWindow(overrides: Partial<BookableWindow> = {}): BookableWindow {
  return {
    openTime: '06:00',
    closeTime: '22:00',
    maxAdvanceDays: 30,
    minDurationMinutes: 30,
    maxDurationMinutes: 120,
    slotMinutes: 30,
    ...overrides,
  };
}

/** A facility as the server returns it; override what a test cares about. */
export function aFacility(overrides: Partial<Facility> = {}): Facility {
  return {
    id: 'fac-1',
    name: 'Clubhouse',
    approvalPolicy: 'AUTO',
    capacity: 50,
    bookableWindow: aWindow(overrides.bookableWindow),
    active: true,
    createdAt: '2024-05-01T04:30:00Z',
    updatedAt: '2024-05-01T04:30:00Z',
    ...overrides,
  };
}

/** A booking as the server returns it; override what a test cares about. */
export function aBooking(overrides: Partial<Booking> = {}): Booking {
  return {
    id: 'bk-1',
    facilityId: 'fac-1',
    facilityName: 'Clubhouse',
    flatId: FLAT_ID,
    flatIdentifier: 'A-101',
    buildingName: 'Tower A',
    requestedByUserId: 'u1',
    startAt: '2024-05-10T04:30:00Z',
    endAt: '2024-05-10T05:30:00Z',
    attendees: 4,
    status: 'CONFIRMED',
    decidedByUserId: null,
    decidedAt: null,
    cancelledByUserId: null,
    cancelledAt: null,
    noShowRecordedByUserId: null,
    noShowRecordedAt: null,
    createdAt: '2024-05-01T04:30:00Z',
    version: 0,
    ...overrides,
  };
}

export function pageOf<T>(content: T[]) {
  return { content, page: 0, size: 20, totalElements: content.length, totalPages: content.length ? 1 : 0 };
}
