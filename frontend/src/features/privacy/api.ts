import { keepPreviousData, useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { apiClient } from '@/lib';
import type { Page } from '@/features/property/api';

/**
 * Privacy notice, consent, and data-principal requests (Req 18.5-18.7, 25.1-25.3). No society id
 * is ever sent: scope comes from the session. Handling requests needs PRIVACY_REQUEST_HANDLE,
 * which the server enforces on every call.
 */

export type LawfulGround = 'CONSENT' | 'CONTRACT' | 'LEGAL_OBLIGATION' | 'LEGITIMATE_USE' | string;

export interface PurposeInfo {
  purpose: string;
  description: string;
  lawfulGround: LawfulGround;
  consentRequired: boolean;
}

export interface PrivacyNotice {
  version: string;
  summary: string;
  purposes: PurposeInfo[];
}

export interface Consent {
  userId: string;
  purpose: string;
  lawfulGround: LawfulGround;
  noticeVersion: string;
  granted: boolean;
  grantedAt: string | null;
  withdrawnAt: string | null;
}

export type RequestType = 'access' | 'correction' | 'erasure';
export type RequestStatus = 'submitted' | 'fulfilled' | 'rejected';
export type RequestOutcome = 'FULFIL' | 'REJECT';

export const REQUEST_TYPE_LABELS: Readonly<Record<RequestType, string>> = {
  access: 'Access my data',
  correction: 'Correct my name',
  erasure: 'Erase my data',
};

export const REQUEST_STATUS_LABELS: Readonly<Record<RequestStatus, string>> = {
  submitted: 'Open',
  fulfilled: 'Fulfilled',
  rejected: 'Rejected',
};

export interface DataPrincipalRequest {
  id: string;
  subjectUserId: string;
  requestedByUserId: string;
  type: RequestType;
  status: RequestStatus;
  details: string | null;
  resolutionNote: string | null;
  handledByUserId: string | null;
  handledAt: string | null;
  createdAt: string;
  /** Present only on the response that fulfils an access request. */
  export: unknown | null;
  retained: string[] | null;
}

export const PRIVACY_PAGE_SIZE = 20;

const keys = {
  notice: ['privacy', 'notice'] as const,
  consents: ['privacy', 'consents'] as const,
  mine: (page: number) => ['privacy', 'requests', 'mine', page] as const,
  queue: (status: string, page: number) => ['privacy', 'requests', 'queue', status, page] as const,
  requests: ['privacy', 'requests'] as const,
};

export function usePrivacyNotice() {
  return useQuery({
    queryKey: keys.notice,
    queryFn: ({ signal }) => apiClient.get<PrivacyNotice>('/privacy/notice', { signal }),
  });
}

export function useMyConsents() {
  return useQuery({
    queryKey: keys.consents,
    queryFn: ({ signal }) => apiClient.get<Consent[]>('/privacy/consents', { signal }),
  });
}

export function useRecordConsent() {
  const qc = useQueryClient();
  return useMutation({
    mutationFn: ({ purpose, noticeVersion }: { purpose: string; noticeVersion: string }) =>
      apiClient.put<Consent>(`/privacy/consents/${encodeURIComponent(purpose)}`, { noticeVersion }),
    onSuccess: () => qc.invalidateQueries({ queryKey: keys.consents }),
  });
}

export function useWithdrawConsent() {
  const qc = useQueryClient();
  return useMutation({
    mutationFn: (purpose: string) => apiClient.delete<Consent>(`/privacy/consents/${encodeURIComponent(purpose)}`),
    onSuccess: () => qc.invalidateQueries({ queryKey: keys.consents }),
  });
}

export function useMyRequests(page: number) {
  return useQuery({
    queryKey: keys.mine(page),
    queryFn: ({ signal }) =>
      apiClient.get<Page<DataPrincipalRequest>>('/privacy/requests/mine', {
        query: { page, size: PRIVACY_PAGE_SIZE },
        signal,
      }),
    placeholderData: keepPreviousData,
  });
}

export function useSubmitRequest() {
  const qc = useQueryClient();
  return useMutation({
    mutationFn: (input: { type: RequestType; details: string | null }) =>
      apiClient.post<DataPrincipalRequest>('/privacy/requests', { subjectUserId: null, ...input }),
    onSuccess: () => qc.invalidateQueries({ queryKey: keys.requests }),
  });
}

export function useRequestQueue(status: RequestStatus | '', page: number, enabled: boolean) {
  return useQuery({
    queryKey: keys.queue(status, page),
    queryFn: ({ signal }) =>
      apiClient.get<Page<DataPrincipalRequest>>('/privacy/requests', {
        query: { status: status || undefined, page, size: PRIVACY_PAGE_SIZE },
        signal,
      }),
    placeholderData: keepPreviousData,
    enabled,
  });
}

export function useProcessRequest() {
  const qc = useQueryClient();
  return useMutation({
    mutationFn: ({ id, outcome, note }: { id: string; outcome: RequestOutcome; note: string | null }) =>
      apiClient.post<DataPrincipalRequest>(`/privacy/requests/${encodeURIComponent(id)}/process`, { outcome, note }),
    onSuccess: () => qc.invalidateQueries({ queryKey: keys.requests }),
  });
}
