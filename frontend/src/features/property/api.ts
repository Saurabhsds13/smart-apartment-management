import { keepPreviousData, useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { apiClient } from '@/lib';

/** Mirrors the backend BuildingView / FlatView / PageResponse contracts. */
export interface Building {
  id: string;
  name: string;
  wing: string | null;
  flatCount: number;
  createdAt: string;
}

export interface Flat {
  id: string;
  buildingId: string;
  buildingName: string | null;
  identifier: string;
  floor: number | null;
  areaSqFt: number | null;
}

export interface Page<T> {
  content: T[];
  page: number;
  size: number;
  totalElements: number;
  totalPages: number;
}

export interface BuildingInput {
  name: string;
  wing: string | null;
}

export interface FlatInput {
  identifier: string;
  floor: number | null;
  areaSqFt: number | null;
}

export const PAGE_SIZE = 20;

// Query keys carry no society id: scope comes from the server session, and the
// cache is cleared on sign-out (Req 1.2, BR1).
const keys = {
  buildings: ['buildings'] as const,
  building: (id: string) => ['buildings', 'detail', id] as const,
  flats: (buildingId: string) => ['flats', buildingId] as const,
};

export function useBuildings(q: string, page: number) {
  return useQuery({
    queryKey: [...keys.buildings, 'list', q, page],
    queryFn: ({ signal }) =>
      apiClient.get<Page<Building>>('/buildings', { query: { q: q || undefined, page, size: PAGE_SIZE }, signal }),
    placeholderData: keepPreviousData,
  });
}

export function useBuilding(id: string) {
  return useQuery({
    queryKey: keys.building(id),
    queryFn: ({ signal }) => apiClient.get<Building>(`/buildings/${encodeURIComponent(id)}`, { signal }),
  });
}

export function useFlats(buildingId: string, q: string, page: number) {
  return useQuery({
    queryKey: [...keys.flats(buildingId), q, page],
    queryFn: ({ signal }) =>
      apiClient.get<Page<Flat>>(`/buildings/${encodeURIComponent(buildingId)}/flats`, {
        query: { q: q || undefined, page, size: PAGE_SIZE },
        signal,
      }),
    placeholderData: keepPreviousData,
  });
}

export function useSaveBuilding() {
  const qc = useQueryClient();
  return useMutation({
    mutationFn: ({ id, input }: { id?: string; input: BuildingInput }) =>
      id
        ? apiClient.put<Building>(`/buildings/${encodeURIComponent(id)}`, input)
        : apiClient.post<Building>('/buildings', input),
    onSuccess: () => qc.invalidateQueries({ queryKey: keys.buildings }),
  });
}

export function useDeleteBuilding() {
  const qc = useQueryClient();
  return useMutation({
    mutationFn: (id: string) => apiClient.delete<void>(`/buildings/${encodeURIComponent(id)}`),
    onSuccess: () => qc.invalidateQueries({ queryKey: keys.buildings }),
  });
}

export function useSaveFlat(buildingId: string) {
  const qc = useQueryClient();
  return useMutation({
    mutationFn: ({ id, input }: { id?: string; input: FlatInput }) =>
      id
        ? apiClient.put<Flat>(`/flats/${encodeURIComponent(id)}`, input)
        : apiClient.post<Flat>(`/buildings/${encodeURIComponent(buildingId)}/flats`, input),
    onSuccess: () => {
      void qc.invalidateQueries({ queryKey: keys.flats(buildingId) });
      void qc.invalidateQueries({ queryKey: keys.buildings });
    },
  });
}

export function useDeleteFlat(buildingId: string) {
  const qc = useQueryClient();
  return useMutation({
    mutationFn: (id: string) => apiClient.delete<void>(`/flats/${encodeURIComponent(id)}`),
    onSuccess: () => {
      void qc.invalidateQueries({ queryKey: keys.flats(buildingId) });
      void qc.invalidateQueries({ queryKey: keys.buildings });
    },
  });
}
