import { usePermissions } from '@/hooks';
import type { Permission } from '@/lib';

/** The permission that opens the reports screen (Req 14.4). */
export const REPORT_PERMISSION: Permission = 'REPORT_GENERATE';

export interface ReportAccess {
  /** Sees and can generate the society's reports. */
  canView: boolean;
}

/**
 * UX affordance only (Req 17.1): the server authorizes every report call and answers 403 when the
 * client lacks REPORT_GENERATE, regardless of what the client renders.
 */
export function useReportAccess(): ReportAccess {
  const { has } = usePermissions();
  return { canView: has(REPORT_PERMISSION) };
}
