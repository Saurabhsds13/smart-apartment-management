import type { Permission } from '@/lib/session';

/**
 * Navigation model for the application shell.
 *
 * Only features that actually exist are listed; entries are added as each
 * milestone ships, so the shell never shows a link to an unbuilt screen.
 * Filtering by permission is a UX affordance ONLY: the server authorizes every
 * route and operation regardless (Req 17.1).
 */
export interface NavItem {
  readonly key: string;
  readonly label: string;
  readonly to: string;
  /** Permissions required to show this item; empty means any signed-in user. */
  readonly requires?: ReadonlyArray<Permission>;
  /** 'any' (default) shows the item if the user holds any required permission. */
  readonly match?: 'any' | 'all';
  /** Only shown to society members (a session with a society), never to platform-scope actors. */
  readonly societyOnly?: boolean;
  /** Only shown to platform-scope admins (session.platformAdmin); platform admins have no society. */
  readonly platformOnly?: boolean;
}

export const PRIMARY_NAV: ReadonlyArray<NavItem> = [
  { key: 'overview', label: 'Overview', to: '/', requires: [] },
  {
    key: 'buildings',
    label: 'Buildings & flats',
    to: '/buildings',
    requires: ['PROPERTY_STRUCTURE_MANAGE'],
  },
  { key: 'residents', label: 'Residents', to: '/residents', requires: ['RESIDENT_MANAGE'] },
  // Guided setup and CSV import of flats/residents (task 39.2; Req 4.1, 13.1).
  {
    key: 'onboarding',
    label: 'Setup & import',
    to: '/onboarding',
    requires: ['PROPERTY_STRUCTURE_MANAGE'],
    societyOnly: true,
  },
  // Every society member has their own notifications (Req 15.2); no permission gate.
  { key: 'notifications', label: 'Notifications', to: '/notifications', requires: [], societyOnly: true },
  // The server filters a resident's list to their target scope (Req 6.7).
  {
    key: 'announcements',
    label: 'Announcements',
    to: '/announcements',
    requires: ['ANNOUNCEMENT_VIEW'],
    societyOnly: true,
  },
  // Residents raise, managers assign, staff work their assignments (Req 7.1, 7.3, 7.5).
  {
    key: 'maintenance',
    label: 'Maintenance',
    to: '/maintenance',
    requires: ['MAINTENANCE_REQUEST_RAISE', 'MAINTENANCE_REQUEST_ASSIGN', 'MAINTENANCE_REQUEST_UPDATE_STATUS'],
    match: 'any',
    societyOnly: true,
  },
  // Billing (Req 8.1, 8.12): rule configuration, invoice runs, and collection status.
  {
    key: 'charge-rules',
    label: 'Charge rules',
    to: '/billing/charge-rules',
    requires: ['CHARGE_RULE_CONFIGURE'],
    societyOnly: true,
  },
  {
    key: 'invoices',
    label: 'Invoicing',
    to: '/billing/invoices',
    requires: ['DUES_VIEW', 'INVOICE_GENERATE'],
    match: 'any',
    societyOnly: true,
  },
  {
    key: 'collection',
    label: 'Collection status',
    to: '/billing/collection',
    requires: ['DUES_VIEW', 'INVOICE_GENERATE'],
    match: 'any',
    societyOnly: true,
  },
  // Payments and account credit (Req 9.1, 9.5): record payments, review receipts, allocate credit.
  {
    key: 'payments',
    label: 'Payments',
    to: '/billing/payments',
    requires: ['PAYMENT_RECORD', 'DUES_VIEW'],
    match: 'any',
    societyOnly: true,
  },
  {
    key: 'credits',
    label: 'Account credit',
    to: '/billing/credits',
    requires: ['DUES_VIEW'],
    match: 'any',
    societyOnly: true,
  },
  // Guards/admins record entries and exits; residents approve/deny from a notification link (Req 10.1, 11.2).
  {
    key: 'visitors',
    label: 'Visitors',
    to: '/visitors',
    requires: ['VISITOR_RECORD', 'VISITOR_LOG_VIEW'],
    match: 'any',
    societyOnly: true,
  },
  // Facilities and bookings (Req 12.1, 12.2): configure facilities, request and manage bookings.
  {
    key: 'facilities',
    label: 'Facilities',
    to: '/facilities',
    requires: ['FACILITY_CONFIGURE', 'BOOKING_MANAGE', 'BOOKING_VIEW'],
    match: 'any',
    societyOnly: true,
  },
  {
    key: 'bookings',
    label: 'Bookings',
    to: '/bookings',
    requires: ['FACILITY_CONFIGURE', 'BOOKING_MANAGE', 'BOOKING_VIEW'],
    match: 'any',
    societyOnly: true,
  },
  // Tenant-scoped financial and operational reports (Req 14.1, 14.4).
  {
    key: 'reports',
    label: 'Reports',
    to: '/reports',
    requires: ['REPORT_GENERATE'],
    societyOnly: true,
  },
  // Owners and tenants manage family members of their own flat (Req 5.3, 5.7).
  {
    key: 'my-household',
    label: 'My household',
    to: '/my-household',
    requires: ['FAMILY_MEMBER_MANAGE'],
    societyOnly: true,
  },
  // Privacy self-service and grievances are open to every society member (Req 18.5-18.7, 25.1-25.4).
  { key: 'privacy', label: 'Privacy & data', to: '/privacy', requires: [], societyOnly: true },
  { key: 'grievances', label: 'Grievances', to: '/grievances', requires: [], societyOnly: true },
  // Handler views for data-principal requests and compliance records (Req 25.1-25.8).
  {
    key: 'data-requests',
    label: 'Data requests',
    to: '/privacy/requests',
    requires: ['PRIVACY_REQUEST_HANDLE'],
    societyOnly: true,
  },
  // Platform admins reach compliance records too, so this entry is not society-gated.
  { key: 'compliance', label: 'Compliance', to: '/compliance', requires: ['PRIVACY_REQUEST_HANDLE'] },
  // Platform administration (Req 13.1, 13.3, 13.6): onboarding, lifecycle, metrics, audited
  // drill-down. Shown only to platform-scope admins, who have no society (so never societyOnly).
  {
    key: 'platform',
    label: 'Platform',
    to: '/platform',
    requires: [],
    platformOnly: true,
  },
];

export function filterNavByPermissions(
  items: ReadonlyArray<NavItem>,
  hasAny: (permissions: ReadonlyArray<Permission>) => boolean,
  hasAll: (permissions: ReadonlyArray<Permission>) => boolean,
  inSociety = false,
  isPlatformAdmin = false,
): ReadonlyArray<NavItem> {
  return items.filter((item) => {
    // Platform-only items are reserved for platform-scope admins and hidden from everyone else;
    // conversely a platform item is the only thing a society-gated filter must not suppress.
    if (item.platformOnly && !isPlatformAdmin) {
      return false;
    }
    if (item.societyOnly && !inSociety) {
      return false;
    }
    if (!item.requires || item.requires.length === 0) {
      return true;
    }
    return item.match === 'all' ? hasAll(item.requires) : hasAny(item.requires);
  });
}
