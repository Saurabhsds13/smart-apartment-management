import type { VisitorRecord } from './api';

export const society = { id: 's1', name: 'Green Acres' };

/** A visitor record as the server returns it; override what a test cares about. */
export function aVisitor(overrides: Partial<VisitorRecord> = {}): VisitorRecord {
  return {
    id: 'v1',
    flatId: 'f1',
    flatIdentifier: 'A-101',
    buildingName: 'Tower A',
    visitorName: 'Ramesh Courier',
    contact: '9876543210',
    status: 'INSIDE',
    entryAt: '2024-05-01T04:30:00Z',
    entryRecordedByUserId: 'guard-1',
    exitAt: null,
    exitRecordedByUserId: null,
    decision: null,
    decisionAt: null,
    version: 0,
    ...overrides,
  };
}

export function pageOf<T>(content: T[]) {
  return { content, page: 0, size: 20, totalElements: content.length, totalPages: content.length ? 1 : 0 };
}
