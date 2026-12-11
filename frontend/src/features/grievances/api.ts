import { keepPreviousData, useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { apiClient } from '@/lib';
import type { Page } from '@/features/property/api';

/** Grievances (Req 25.4). Scope comes from the session; handling needs PRIVACY_REQUEST_HANDLE. */

export type GrievanceStatus = 'OPEN' | 'IN_PROGRESS' | 'RESOLVED' | 'CLOSED';

export const GRIEVANCE_STATUS_LABELS: Readonly<Record<GrievanceStatus, string>> = {
  OPEN: 'Open',
  IN_PROGRESS: 'In progress',
  RESOLVED: 'Resolved',
  CLOSED: 'Closed',
};

/** Mirrors GrievanceStatus.canMoveTo on the server; the server stays authoritative. */
export const NEXT_STATUSES: Readonly<Record<GrievanceStatus, ReadonlyArray<GrievanceStatus>>> = {
  OPEN: ['IN_PROGRESS', 'RESOLVED', 'CLOSED'],
  IN_PROGRESS: ['RESOLVED', 'CLOSED'],
  RESOLVED: ['CLOSED'],
  CLOSED: [],
};

export interface Grievance {
  id: string;
  raisedByUserId: string;
  details: string;
  status: GrievanceStatus;
  resolutionNote: string | null;
  handledByUserId: string | null;
  handledAt: string | null;
  createdAt: string;
}

export const GRIEVANCE_PAGE_SIZE = 20;

const root = ['grievances'] as const;

export function useMyGrievances(page: number) {
  return useQuery({
    queryKey: [...root, 'mine', page],
    queryFn: ({ signal }) =>
      apiClient.get<Page<Grievance>>('/grievances/mine', { query: { page, size: GRIEVANCE_PAGE_SIZE }, signal }),
    placeholderData: keepPreviousData,
  });
}

export function useGrievanceQueue(status: GrievanceStatus | '', page: number, enabled: boolean) {
  return useQuery({
    queryKey: [...root, 'queue', status, page],
    queryFn: ({ signal }) =>
      apiClient.get<Page<Grievance>>('/grievances', {
        query: { status: status || undefined, page, size: GRIEVANCE_PAGE_SIZE },
        signal,
      }),
    placeholderData: keepPreviousData,
    enabled,
  });
}

export function useRaiseGrievance() {
  const qc = useQueryClient();
  return useMutation({
    mutationFn: (details: string) => apiClient.post<Grievance>('/grievances', { details }),
    onSuccess: () => qc.invalidateQueries({ queryKey: root }),
  });
}

export function useUpdateGrievanceStatus() {
  const qc = useQueryClient();
  return useMutation({
    mutationFn: ({ id, status, resolutionNote }: { id: string; status: GrievanceStatus; resolutionNote: string | null }) =>
      apiClient.post<Grievance>(`/grievances/${encodeURIComponent(id)}/status`, { status, resolutionNote }),
    onSuccess: () => qc.invalidateQueries({ queryKey: root }),
  });
}
