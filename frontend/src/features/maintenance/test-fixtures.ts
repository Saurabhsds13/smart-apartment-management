import type { MaintenanceRequest } from './api';

export const society = { id: 's1', name: 'Green Acres' };

export const STAFF_ID = '3f2b8c1e-9a4d-4e57-b6a1-0c2d3e4f5a6b';

/** A maintenance request as the server returns it; override what a test cares about. */
export function aRequest(overrides: Partial<MaintenanceRequest> = {}): MaintenanceRequest {
  return {
    id: 'm1',
    flatId: 'f1',
    flatIdentifier: 'A-101',
    buildingName: 'Tower A',
    commonArea: false,
    requestedByUserId: 'resident-1',
    requestedByName: 'Asha Rao',
    description: 'Kitchen tap is leaking.',
    status: 'OPEN',
    assigneeUserId: null,
    assigneeName: null,
    createdAt: '2024-05-01T04:30:00Z',
    statusUpdatedAt: '2024-05-01T04:30:00Z',
    resolvedAt: null,
    version: 0,
    attachments: [],
    ...overrides,
  };
}

export function pageOf<T>(content: T[]) {
  return { content, page: 0, size: 20, totalElements: content.length, totalPages: content.length ? 1 : 0 };
}
