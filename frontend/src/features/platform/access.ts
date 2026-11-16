import { useAuth } from "@/hooks";
import type { Permission } from "@/lib";

/** Permissions that back the platform-admin screens (mirror the backend Permission Matrix). */
export const SOCIETY_LIFECYCLE_MANAGE: Permission = "SOCIETY_LIFECYCLE_MANAGE";
export const PLATFORM_METRICS_VIEW: Permission = "PLATFORM_METRICS_VIEW";

export interface PlatformAccess {
  /** A platform-scope admin; the whole platform area is gated on this (session.platformAdmin). */
  isPlatformAdmin: boolean;
  /** May onboard, suspend, reactivate, and drill into societies. */
  canManageLifecycle: boolean;
  /** May view aggregate platform metrics. */
  canViewMetrics: boolean;
}

/**
 * UX affordance only (Req 17.1): the server authorizes every platform call and answers 403 when
 * the client lacks the permission, regardless of what the client renders. Platform admins operate
 * at platform scope and typically have no society, so the area must not be society-gated.
 */
export function usePlatformAccess(): PlatformAccess {
  const { session, hasPermission } = useAuth();
  const isPlatformAdmin = Boolean(session?.platformAdmin);
  return {
    isPlatformAdmin,
    canManageLifecycle: isPlatformAdmin && hasPermission(SOCIETY_LIFECYCLE_MANAGE),
    canViewMetrics: isPlatformAdmin && hasPermission(PLATFORM_METRICS_VIEW),
  };
}
