import { keepPreviousData, useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { apiClient } from '@/lib';
import type { Page } from '@/features/property/api';

export type ResidentRelation = 'OWNER' | 'TENANT' | 'FAMILY';

export const RELATION_LABELS: Readonly<Record<ResidentRelation, string>> = {
  OWNER: 'Owner',
  TENANT: 'Tenant',
  FAMILY: 'Family member',
};

/** Mirrors the backend ResidentView contract; `id` is the association id. */
export interface Resident {
  id: string;
  flatId: string;
  flatIdentifier: string | null;
  buildingName: string | null;
  userId: string;
  fullName: string | null;
  email: string | null;
  relation: ResidentRelation;
  parentAssociationId: string | null;
  startAt: string;
  endAt: string | null;
  active: boolean;
}

export interface ResidentInput {
  userId: string;
  relation: ResidentRelation;
  parentAssociationId: string | null;
}

export const RESIDENTS_PAGE_SIZE = 20;

// No society id anywhere: tenant scope comes from the session (Req 1.2, BR1).
const keys = {
  all: ['residents'] as const,
  directory: (q: string, page: number) => ['residents', 'directory', q, page] as const,
  flat: (flatId: string) => ['residents', 'flat', flatId] as const,
};

export function useResidentDirectory(q: string, page: number) {
  return useQuery({
    queryKey: keys.directory(q, page),
    queryFn: ({ signal }) =>
      apiClient.get<Page<Resident>>('/residents', {
        query: { q: q || undefined, page, size: RESIDENTS_PAGE_SIZE },
        signal,
      }),
    placeholderData: keepPreviousData,
  });
}

/** The signed-in member's own active flats (any member; no directory permission needed). */
export function useMyResidencies() {
  return useQuery({
    queryKey: [...keys.all, 'mine'],
    queryFn: ({ signal }) => apiClient.get<Resident[]>('/residents/mine', { signal }),
  });
}

export function useFlatResidents(flatId: string, includeEnded: boolean) {
  return useQuery({
    queryKey: [...keys.flat(flatId), includeEnded],
    queryFn: ({ signal }) =>
      apiClient.get<Resident[]>(`/flats/${encodeURIComponent(flatId)}/residents`, {
        query: { includeEnded },
        signal,
      }),
    placeholderData: keepPreviousData,
  });
}

export function useAddResident(flatId: string) {
  const qc = useQueryClient();
  return useMutation({
    mutationFn: (input: ResidentInput) =>
      apiClient.post<Resident>(`/flats/${encodeURIComponent(flatId)}/residents`, input),
    onSuccess: () => qc.invalidateQueries({ queryKey: keys.all }),
  });
}

export function useEndResident(flatId: string) {
  const qc = useQueryClient();
  return useMutation({
    mutationFn: (associationId: string) =>
      apiClient.post<Resident>(
        `/flats/${encodeURIComponent(flatId)}/residents/${encodeURIComponent(associationId)}/end`,
      ),
    onSuccess: () => qc.invalidateQueries({ queryKey: keys.all }),
  });
}

/** Display name for a resident, falling back to email, then a neutral label. */
export function residentName(r: Pick<Resident, 'fullName' | 'email'>): string {
  return r.fullName?.trim() || r.email || 'Unnamed resident';
}
