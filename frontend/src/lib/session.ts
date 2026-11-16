/**
 * Session + permission model returned by the server for the current actor
 * (GET /api/v1/auth/session).
 *
 * SECURITY NOTE (Req 17.1): everything here is a UX affordance only. The server
 * is the single authority for authorization and enforces it on every protected
 * operation. The client uses these permissions purely to decide which
 * navigation entries and action controls to render, and it never sends a
 * society id to scope data (tenant scope is derived from the session, Req 1.2).
 */

/** Platform roles (mirrors the backend MembershipRole enum). */
export type Role =
  | 'PLATFORM_ADMIN'
  | 'SOCIETY_ADMIN'
  | 'FACILITY_MANAGER'
  | 'ACCOUNTANT'
  | 'SECURITY_GUARD'
  | 'OWNER'
  | 'TENANT_RESIDENT'
  | 'FAMILY_MEMBER'
  | 'MAINTENANCE_STAFF'
  | 'VENDOR'
  | 'AUDITOR';

/**
 * Permission names from the server's Permission Matrix (e.g.
 * "PROPERTY_STRUCTURE_MANAGE"). Treated as an opaque allow-list.
 */
export type Permission = string;

export interface SessionSociety {
  readonly id: string;
  readonly name: string;
}

export interface SessionUser {
  readonly id: string;
  readonly displayName: string;
  readonly email?: string;
}

export interface Session {
  readonly user: SessionUser;
  readonly roles: ReadonlyArray<Role>;
  readonly permissions: ReadonlyArray<Permission>;
  /** The society the session operates within; absent for platform-scope actors. */
  readonly society?: SessionSociety;
  readonly platformAdmin: boolean;
  /** A privileged user who must enroll MFA before anything else is allowed (Req 24.9). */
  readonly mfaEnrollmentRequired: boolean;
}

/** Human-readable role labels for display. */
export const ROLE_LABELS: Readonly<Record<Role, string>> = {
  PLATFORM_ADMIN: 'Platform admin',
  SOCIETY_ADMIN: 'Society admin',
  FACILITY_MANAGER: 'Facility manager',
  ACCOUNTANT: 'Accountant',
  SECURITY_GUARD: 'Security',
  OWNER: 'Owner',
  TENANT_RESIDENT: 'Tenant',
  FAMILY_MEMBER: 'Family member',
  MAINTENANCE_STAFF: 'Maintenance staff',
  VENDOR: 'Vendor',
  AUDITOR: 'Auditor',
};
