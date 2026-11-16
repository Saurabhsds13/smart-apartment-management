import { keepPreviousData, useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { apiClient } from '@/lib';
import type { Page } from '@/features/property/api';
import { notificationKeys } from '@/features/notifications/api';

/** Mirrors the backend MaintenanceStatus enum (Req 7.1, 7.3, 7.5). */
export type MaintenanceStatus = 'OPEN' | 'ASSIGNED' | 'IN_PROGRESS' | 'RESOLVED';

/** Status names shown as text everywhere, so state never relies on colour alone (Req 19.1). */
export const STATUS_LABELS: Readonly<Record<MaintenanceStatus, string>> = {
  OPEN: 'Open',
  ASSIGNED: 'Assigned',
  IN_PROGRESS: 'In progress',
  RESOLVED: 'Resolved',
};

/** Mirrors the backend MaintenanceRequestView contract. `flatId === null` means a common area. */
export interface MaintenanceRequest {
  id: string;
  flatId: string | null;
  flatIdentifier: string | null;
  buildingName: string | null;
  commonArea: boolean;
  requestedByUserId: string;
  requestedByName: string | null;
  description: string;
  status: MaintenanceStatus;
  assigneeUserId: string | null;
  assigneeName: string | null;
  createdAt: string;
  statusUpdatedAt: string | null;
  resolvedAt: string | null;
  version: number;
}

/** Body of POST /maintenance-requests: a flat id, or `commonArea: true` with no flat. */
export interface MaintenanceRequestInput {
  flatId: string | null;
  commonArea: boolean;
  description: string;
}

export type MaintenanceFilter = MaintenanceStatus | 'ALL';

export const MAINTENANCE_PAGE_SIZE = 20;

// No society or user id in the keys: the server scopes the list to the session's
// society and, for non-managers, to requests they raised or are assigned (Req 1.2, 7.7).
export const maintenanceKeys = {
  all: ['maintenance-requests'] as const,
  list: (filter: MaintenanceFilter, page: number) => ['maintenance-requests', 'list', filter, page] as const,
  detail: (id: string) => ['maintenance-requests', 'detail', id] as const,
};

/** "Common area", or the building and flat the request is about. */
export function locationText(r: Pick<MaintenanceRequest, 'commonArea' | 'flatId' | 'flatIdentifier' | 'buildingName'>): string {
  if (r.commonArea || !r.flatId) return 'Common area';
  if (r.flatIdentifier && r.buildingName) return `${r.buildingName} · Flat ${r.flatIdentifier}`;
  return r.flatIdentifier ? `Flat ${r.flatIdentifier}` : 'A flat';
}

export function useMaintenanceRequests(filter: MaintenanceFilter, page: number) {
  return useQuery({
    queryKey: maintenanceKeys.list(filter, page),
    queryFn: ({ signal }) =>
      apiClient.get<Page<MaintenanceRequest>>('/maintenance-requests', {
        query: { status: filter === 'ALL' ? undefined : filter, page, size: MAINTENANCE_PAGE_SIZE },
        signal,
      }),
    placeholderData: keepPreviousData,
  });
}

export function useMaintenanceRequest(id: string) {
  return useQuery({
    queryKey: maintenanceKeys.detail(id),
    queryFn: ({ signal }) =>
      apiClient.get<MaintenanceRequest>(`/maintenance-requests/${encodeURIComponent(id)}`, { signal }),
  });
}

/** Refreshes every maintenance view and the notification badge after a write. */
function useAfterWrite() {
  const qc = useQueryClient();
  return (updated: MaintenanceRequest): void => {
    qc.setQueryData(maintenanceKeys.detail(updated.id), updated);
    void qc.invalidateQueries({ queryKey: maintenanceKeys.all });
    // Resolving notifies the requester (Req 7.6); the actor may be that requester.
    void qc.invalidateQueries({ queryKey: notificationKeys.all });
  };
}

export function useRaiseMaintenanceRequest() {
  const afterWrite = useAfterWrite();
  return useMutation({
    mutationFn: (input: MaintenanceRequestInput) =>
      apiClient.post<MaintenanceRequest>('/maintenance-requests', input),
    onSuccess: afterWrite,
  });
}

export function useAssignMaintenanceRequest(id: string) {
  const afterWrite = useAfterWrite();
  return useMutation({
    mutationFn: (assigneeUserId: string) =>
      apiClient.post<MaintenanceRequest>(`/maintenance-requests/${encodeURIComponent(id)}/assign`, { assigneeUserId }),
    onSuccess: afterWrite,
  });
}

export function useUpdateMaintenanceStatus(id: string) {
  const afterWrite = useAfterWrite();
  return useMutation({
    mutationFn: (status: Extract<MaintenanceStatus, 'IN_PROGRESS' | 'RESOLVED'>) =>
      apiClient.post<MaintenanceRequest>(`/maintenance-requests/${encodeURIComponent(id)}/status`, { status }),
    onSuccess: afterWrite,
  });
}
