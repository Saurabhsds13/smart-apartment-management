import { keepPreviousData, useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { apiClient } from '@/lib';
import type { Page } from '@/features/property/api';
import { notificationKeys } from '@/features/notifications/api';

/** Mirrors the backend VisitorStatus / VisitDecision enums (Req 10.1, 11.2). */
export type VisitorStatus = 'INSIDE' | 'EXITED';
export type VisitDecision = 'APPROVED' | 'DENIED';

/** Mirrors the backend VisitorRecordView contract. `flatId === null` means a visit not linked to a flat. */
export interface VisitorRecord {
  id: string;
  flatId: string | null;
  flatIdentifier: string | null;
  buildingName: string | null;
  visitorName: string;
  contact: string | null;
  status: VisitorStatus;
  entryAt: string;
  entryRecordedByUserId: string;
  exitAt: string | null;
  exitRecordedByUserId: string | null;
  decision: VisitDecision | null;
  decisionAt: string | null;
  version: number;
}

/** Body of POST /visitors; `flatId: null` records a visit that is not linked to a flat. */
export interface VisitorEntryInput {
  visitorName: string;
  contact: string | null;
  flatId: string | null;
}

export type VisitorFilter = VisitorStatus | 'ALL';

export const VISITOR_PAGE_SIZE = 20;

/** Status and decision are always shown as text, never colour alone (Req 19.1). */
export const VISITOR_STATUS_LABELS: Readonly<Record<VisitorStatus, string>> = {
  INSIDE: 'Inside',
  EXITED: 'Exited',
};

export function decisionLabel(decision: VisitDecision | null): string {
  return decision === 'APPROVED' ? 'Approved' : decision === 'DENIED' ? 'Denied' : 'Pending';
}

// No society or user id in the keys: the server scopes records to the session (Req 1.2).
export const visitorKeys = {
  all: ['visitors'] as const,
  list: (filter: VisitorFilter, page: number) => ['visitors', 'list', filter, page] as const,
  detail: (id: string) => ['visitors', 'detail', id] as const,
};

/** "Common area", or the building and flat being visited. */
export function visitLocationText(r: Pick<VisitorRecord, 'flatId' | 'flatIdentifier' | 'buildingName'>): string {
  if (!r.flatId) return 'Common area';
  if (r.flatIdentifier && r.buildingName) return `${r.buildingName} \u00B7 Flat ${r.flatIdentifier}`;
  return r.flatIdentifier ? `Flat ${r.flatIdentifier}` : 'A flat';
}

export function useVisitorLog(filter: VisitorFilter, page: number, enabled = true) {
  return useQuery({
    queryKey: visitorKeys.list(filter, page),
    queryFn: ({ signal }) =>
      apiClient.get<Page<VisitorRecord>>('/visitors', {
        query: { status: filter === 'ALL' ? undefined : filter, page, size: VISITOR_PAGE_SIZE },
        signal,
      }),
    placeholderData: keepPreviousData,
    enabled,
  });
}

export function useVisitor(id: string) {
  return useQuery({
    queryKey: visitorKeys.detail(id),
    queryFn: ({ signal }) => apiClient.get<VisitorRecord>(`/visitors/${encodeURIComponent(id)}`, { signal }),
  });
}

/** Refreshes every visitor view and the notification badge after a write. */
function useAfterWrite() {
  const qc = useQueryClient();
  return (updated: VisitorRecord): void => {
    qc.setQueryData(visitorKeys.detail(updated.id), updated);
    void qc.invalidateQueries({ queryKey: visitorKeys.all });
    // Entries and decisions notify other people; the actor's own badge may change too.
    void qc.invalidateQueries({ queryKey: notificationKeys.all });
  };
}

export function useRecordVisitorEntry() {
  const afterWrite = useAfterWrite();
  return useMutation({
    mutationFn: (input: VisitorEntryInput) => apiClient.post<VisitorRecord>('/visitors', input),
    onSuccess: afterWrite,
  });
}

export function useRecordVisitorExit() {
  const afterWrite = useAfterWrite();
  return useMutation({
    mutationFn: (id: string) => apiClient.post<VisitorRecord>(`/visitors/${encodeURIComponent(id)}/exit`),
    onSuccess: afterWrite,
  });
}

export function useDecideVisit(id: string) {
  const afterWrite = useAfterWrite();
  return useMutation({
    mutationFn: (decision: VisitDecision) =>
      apiClient.post<VisitorRecord>(`/visitors/${encodeURIComponent(id)}/decision`, { decision }),
    onSuccess: afterWrite,
  });
}
