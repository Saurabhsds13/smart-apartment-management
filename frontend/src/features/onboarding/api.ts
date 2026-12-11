import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { apiClient } from '@/lib';

/** Mirrors the backend onboarding contracts (task 39.2). */
export type ImportKind = 'FLATS' | 'RESIDENTS';

export interface OnboardingStep {
  key: 'buildings' | 'flats' | 'residents';
  done: boolean;
  count: number;
}

export interface OnboardingProgress {
  steps: OnboardingStep[];
  complete: boolean;
}

export interface RowError {
  row: number;
  column: string;
  code: string;
  message: string;
}

export interface ImportReport {
  kind: ImportKind;
  totalRows: number;
  validRows: number;
  errors: RowError[];
  errorsTruncated: boolean;
  willCreateBuildings: number;
  willCreateRecords: number;
}

/** Same rule as the server's ImportReport.committable(); the server re-validates on commit. */
export function isCommittable(report: ImportReport): boolean {
  return report.totalRows > 0 && report.errors.length === 0 && !report.errorsTruncated;
}

export interface ImportResult {
  batchId: string;
  kind: ImportKind;
  totalRows: number;
  createdBuildings: number;
  createdRecords: number;
}

/** Mirrors ImportLimits on the server; the server enforces them regardless. */
export const MAX_IMPORT_BYTES = 1024 * 1024;
export const MAX_IMPORT_ROWS = 2000;

/** Header rows of the downloadable templates. */
export const TEMPLATES: Record<ImportKind, string> = {
  FLATS: 'building,wing,flat,floor,area_sq_ft\nTower A,North,101,1,850\n',
  RESIDENTS: 'building,flat,email,relation\nTower A,101,owner@example.com,OWNER\n',
};

const keys = {
  progress: ['onboarding', 'progress'] as const,
};

function form(file: File): FormData {
  const data = new FormData();
  data.append('file', file);
  return data;
}

export function useOnboardingProgress() {
  return useQuery({
    queryKey: keys.progress,
    queryFn: ({ signal }) => apiClient.get<OnboardingProgress>('/onboarding/progress', { signal }),
  });
}

export function usePreviewImport() {
  return useMutation({
    mutationFn: ({ kind, file }: { kind: ImportKind; file: File }) =>
      apiClient.post<ImportReport>(`/onboarding/imports/${kind}/preview`, form(file)),
  });
}

export function useCommitImport() {
  const qc = useQueryClient();
  return useMutation({
    mutationFn: ({ kind, file }: { kind: ImportKind; file: File }) =>
      apiClient.post<ImportResult>(`/onboarding/imports/${kind}`, form(file)),
    onSuccess: () => {
      void qc.invalidateQueries({ queryKey: keys.progress });
      void qc.invalidateQueries({ queryKey: ['buildings'] });
      void qc.invalidateQueries({ queryKey: ['flats'] });
    },
  });
}
