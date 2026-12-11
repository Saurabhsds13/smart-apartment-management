import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { apiClient } from '@/lib';

/**
 * DPDP-readiness records (Req 25.6-25.9). Breach and processor records are platform-level tables:
 * a Society_Admin sees and writes their own society's, a Platform_Admin sees all and names the
 * society when writing. Children's-data flags are per society. Termination is Platform_Admin only
 * and requires a suspended society. Every call is authorized server-side (Req 17.1).
 */

export interface BreachRecord {
  id: string;
  societyId: string | null;
  detectedAt: string;
  summary: string;
  notifiedAt: string | null;
  createdAt: string;
}

export interface ProcessorRecord {
  id: string;
  societyId: string | null;
  vendor: string;
  purpose: string;
  createdAt: string;
}

export type ChildDataHandling = 'GUARDIAN_CONSENT_REQUIRED' | 'RESTRICT_PROCESSING';

export const CHILD_HANDLING_LABELS: Readonly<Record<ChildDataHandling, string>> = {
  GUARDIAN_CONSENT_REQUIRED: 'Guardian consent required',
  RESTRICT_PROCESSING: 'Restrict processing',
};

export interface ChildFlag {
  subjectUserId: string;
  handling: ChildDataHandling;
}

export interface TenantDataExport {
  societyId: string;
  exportedAt: string;
  sections: Record<string, Array<Record<string, unknown>>>;
}

export interface DeletionResult {
  societyId: string;
  deletedBySection: Record<string, number>;
}

const keys = {
  breaches: ['compliance', 'breaches'] as const,
  processors: ['compliance', 'processors'] as const,
  children: ['compliance', 'children'] as const,
};

export function useBreaches() {
  return useQuery({
    queryKey: keys.breaches,
    queryFn: ({ signal }) => apiClient.get<BreachRecord[]>('/compliance/breaches', { signal }),
  });
}

export function useRecordBreach() {
  const qc = useQueryClient();
  return useMutation({
    mutationFn: (input: { societyId: string | null; detectedAt: string; summary: string }) =>
      apiClient.post<BreachRecord>('/compliance/breaches', input),
    onSuccess: () => qc.invalidateQueries({ queryKey: keys.breaches }),
  });
}

export function useMarkBreachNotified() {
  const qc = useQueryClient();
  return useMutation({
    mutationFn: (id: string) =>
      apiClient.post<BreachRecord>(`/compliance/breaches/${encodeURIComponent(id)}/notified`),
    onSuccess: () => qc.invalidateQueries({ queryKey: keys.breaches }),
  });
}

export function useProcessors() {
  return useQuery({
    queryKey: keys.processors,
    queryFn: ({ signal }) => apiClient.get<ProcessorRecord[]>('/compliance/processors', { signal }),
  });
}

export function useRecordProcessor() {
  const qc = useQueryClient();
  return useMutation({
    mutationFn: (input: { societyId: string | null; vendor: string; purpose: string }) =>
      apiClient.post<ProcessorRecord>('/compliance/processors', input),
    onSuccess: () => qc.invalidateQueries({ queryKey: keys.processors }),
  });
}

export function useChildFlags(enabled: boolean) {
  return useQuery({
    queryKey: keys.children,
    queryFn: ({ signal }) => apiClient.get<ChildFlag[]>('/compliance/children', { signal }),
    enabled,
  });
}

export function useFlagChild() {
  const qc = useQueryClient();
  return useMutation({
    mutationFn: ({ userId, handling }: { userId: string; handling: ChildDataHandling }) =>
      apiClient.put<ChildFlag>(`/compliance/children/${encodeURIComponent(userId)}`, { handling }),
    onSuccess: () => qc.invalidateQueries({ queryKey: keys.children }),
  });
}

export function useUnflagChild() {
  const qc = useQueryClient();
  return useMutation({
    mutationFn: (userId: string) => apiClient.delete<void>(`/compliance/children/${encodeURIComponent(userId)}`),
    onSuccess: () => qc.invalidateQueries({ queryKey: keys.children }),
  });
}

/** Platform_Admin only; the society must already be suspended. */
export function useExportSociety() {
  return useMutation({
    mutationFn: ({ id, reason }: { id: string; reason: string }) =>
      apiClient.post<TenantDataExport>(`/platform/societies/${encodeURIComponent(id)}/termination/export`, {
        reason,
        exportAcknowledged: false,
      }),
  });
}

/** Platform_Admin only; irreversible. The server requires the export acknowledgement. */
export function useDeleteSociety() {
  return useMutation({
    mutationFn: ({ id, reason }: { id: string; reason: string }) =>
      apiClient.post<DeletionResult>(`/platform/societies/${encodeURIComponent(id)}/termination/delete`, {
        reason,
        exportAcknowledged: true,
      }),
  });
}
