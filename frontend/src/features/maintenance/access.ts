import { useAuth, usePermissions } from '@/hooks';
import type { Role } from '@/lib';
import type { MaintenanceRequest } from './api';

/** Permissions that open the maintenance screens (any one of them). */
export const MAINTENANCE_PERMISSIONS = [
  'MAINTENANCE_REQUEST_RAISE',
  'MAINTENANCE_REQUEST_ASSIGN',
  'MAINTENANCE_REQUEST_UPDATE_STATUS',
] as const;

/**
 * Roles that hold MAINTENANCE_REQUEST_ASSIGN at society scope. Maintenance staff hold
 * the same permission name only for their own assignments, so the permission alone
 * does not tell a manager apart; the role does (mirrors the server's isManager check).
 */
const MANAGER_ROLES: ReadonlyArray<Role> = ['SOCIETY_ADMIN', 'FACILITY_MANAGER'];

export function isMaintenanceManager(roles: ReadonlyArray<Role>): boolean {
  return roles.some((r) => MANAGER_ROLES.includes(r));
}

export interface MaintenanceAccess {
  canView: boolean;
  canRaise: boolean;
  /** Sees and assigns every request of the society. */
  isManager: boolean;
  /** May start work on / resolve this request: a manager or its assignee. */
  canWorkOn: (r: Pick<MaintenanceRequest, 'assigneeUserId'>) => boolean;
}

/**
 * UX affordances only (Req 17.1): the server authorizes every maintenance call and
 * answers 403/404/409 when the client's guess is wrong.
 */
export function useMaintenanceAccess(): MaintenanceAccess {
  const { session } = useAuth();
  const { has, hasAny } = usePermissions();
  const isManager = has('MAINTENANCE_REQUEST_ASSIGN') && isMaintenanceManager(session?.roles ?? []);
  const userId = session?.user.id;
  const canUpdate = has('MAINTENANCE_REQUEST_UPDATE_STATUS');
  return {
    canView: hasAny(MAINTENANCE_PERMISSIONS),
    canRaise: has('MAINTENANCE_REQUEST_RAISE'),
    isManager,
    canWorkOn: (r) => isManager || (canUpdate && !!userId && r.assigneeUserId === userId),
  };
}
