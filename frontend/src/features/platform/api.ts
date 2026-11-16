import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { apiClient } from "@/lib";

/**
 * Platform-administration queries and mutations (task 32.5; Req 13.1, 13.3, 13.6, 13.7).
 *
 * These are the only cross-society operations in the client, and every one is authorized
 * server-side (Req 17.1): onboarding and lifecycle need SOCIETY_LIFECYCLE_MANAGE, metrics need
 * PLATFORM_METRICS_VIEW, all at platform scope. The drill-down is audited before data is returned
 * (Req 13.6, 13.7), so a reason is always required.
 */

/** Mirrors the backend MetricsResponse JSON: aggregate counts only, never a society row. */
export interface PlatformMetrics {
  totalSocieties: number;
  activeSocieties: number;
  suspendedSocieties: number;
}

/** Mirrors the backend AdminView JSON inside an onboarding response. */
export interface OnboardedAdmin {
  userId: string;
  email: string;
  /** True when a brand-new account was created for the admin (vs. an existing user associated). */
  newAccount: boolean;
}

/** Mirrors the backend OnboardResponse JSON. */
export interface OnboardedSociety {
  societyId: string;
  name: string;
  admin: OnboardedAdmin;
}

/** Body of POST /platform/societies. */
export interface OnboardInput {
  name: string;
  admin: { email: string; fullName: string };
}

/** Mirrors the backend SocietyView JSON from the audited drill-down. */
export interface SocietySnapshot {
  societyId: string;
  name: string;
  active: boolean;
}

export const platformKeys = {
  all: ["platform"] as const,
  metrics: ["platform", "metrics"] as const,
};

/** Aggregate platform metrics (Req 13.6). Requires PLATFORM_METRICS_VIEW; the server authorizes. */
export function usePlatformMetrics(enabled = true) {
  return useQuery({
    queryKey: platformKeys.metrics,
    queryFn: ({ signal }) => apiClient.get<PlatformMetrics>("/platform/metrics", { signal }),
    enabled,
  });
}

/** Onboard a society and its sole initial admin (Req 13.1). Returns the new society + admin. */
export function useOnboardSociety() {
  const qc = useQueryClient();
  return useMutation({
    mutationFn: (input: OnboardInput) => apiClient.post<OnboardedSociety>("/platform/societies", input),
    onSuccess: () => {
      // A new society shifts the aggregate counts.
      void qc.invalidateQueries({ queryKey: platformKeys.metrics });
    },
  });
}

type LifecycleAction = "suspend" | "reactivate";

/**
 * Suspend (blocks sign-in, retains data; Req 13.3) or reactivate (Req 13.4) a society by id. Both
 * require a non-blank reason, which the server records in an audit entry naming the actor.
 */
export function useSocietyLifecycle() {
  const qc = useQueryClient();
  return useMutation({
    mutationFn: ({ id, action, reason }: { id: string; action: LifecycleAction; reason: string }) =>
      apiClient.post<void>(`/platform/societies/${encodeURIComponent(id)}/${action}`, { reason }),
    onSuccess: () => {
      void qc.invalidateQueries({ queryKey: platformKeys.metrics });
    },
  });
}

/**
 * Audited cross-society drill-down (Req 13.6, 13.7). The reason is a required query parameter and
 * the server writes the audit record before returning the snapshot, so the access is always
 * recorded. Not cached: each view is an explicit, audited action.
 */
export function useSocietyDrillDown() {
  return useMutation({
    mutationFn: ({ id, reason }: { id: string; reason: string }) =>
      apiClient.get<SocietySnapshot>(`/platform/societies/${encodeURIComponent(id)}`, { query: { reason } }),
  });
}
