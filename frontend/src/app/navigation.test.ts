import { describe, expect, it } from 'vitest';
import type { Permission } from '@/lib/session';
import { PRIMARY_NAV, filterNavByPermissions, type NavItem } from './navigation';

/**
 * Tests for the pure navigation filter. This is a UX affordance only — the
 * server still authorizes every route/operation (Req 17.1) — but the filter
 * must be correct so the shell never surfaces entries the actor lacks.
 */

/** Build an `any`/`all` predicate pair from a concrete granted set. */
function predicates(granted: ReadonlyArray<Permission>) {
  const set = new Set(granted);
  return {
    hasAny: (perms: ReadonlyArray<Permission>) => perms.some((p) => set.has(p)),
    hasAll: (perms: ReadonlyArray<Permission>) => perms.every((p) => set.has(p)),
  };
}

describe('filterNavByPermissions', () => {
  it('always shows items with no required permissions', () => {
    const { hasAny, hasAll } = predicates([]);
    const result = filterNavByPermissions(PRIMARY_NAV, hasAny, hasAll);

    expect(result.map((i) => i.key)).toContain('overview');
  });

  it('hides items whose required permission is not granted', () => {
    const { hasAny, hasAll } = predicates([]);
    const result = filterNavByPermissions(PRIMARY_NAV, hasAny, hasAll);

    expect(result.map((i) => i.key)).toEqual(['overview']);
  });

  it('shows an item when the single required permission is granted', () => {
    const { hasAny, hasAll } = predicates(['PROPERTY_STRUCTURE_MANAGE']);
    const result = filterNavByPermissions(PRIMARY_NAV, hasAny, hasAll);

    const keys = result.map((i) => i.key);
    expect(keys).toContain('overview');
    expect(keys).toContain('buildings');
  });

  it("treats match 'any' as showing when at least one permission is held", () => {
    const admin: NavItem = {
      key: 'admin',
      label: 'Administration',
      to: '/admin',
      requires: ['society:manage', 'platform:manage'],
      match: 'any',
    };
    const { hasAny, hasAll } = predicates(['platform:manage']);

    const result = filterNavByPermissions([admin], hasAny, hasAll);
    expect(result).toHaveLength(1);
  });

  it("treats match 'all' as requiring every listed permission", () => {
    const needsBoth: NavItem = {
      key: 'needs-both',
      label: 'Needs Both',
      to: '/both',
      requires: ['a:read', 'b:read'],
      match: 'all',
    };
    const onlyOne = predicates(['a:read']);
    expect(filterNavByPermissions([needsBoth], onlyOne.hasAny, onlyOne.hasAll)).toHaveLength(0);

    const both = predicates(['a:read', 'b:read']);
    expect(filterNavByPermissions([needsBoth], both.hasAny, both.hasAll)).toHaveLength(1);
  });

  it('shows every primary entry when all permissions are granted', () => {
    const everything = PRIMARY_NAV.flatMap((i) => i.requires ?? []);
    const { hasAny, hasAll } = predicates(everything);
    // A platform admin in a society sees every entry (platform item included).
    const result = filterNavByPermissions(PRIMARY_NAV, hasAny, hasAll, true, true);

    expect(result).toHaveLength(PRIMARY_NAV.length);
  });

  it('preserves the declared order of items', () => {
    const everything = PRIMARY_NAV.flatMap((i) => i.requires ?? []);
    const { hasAny, hasAll } = predicates(everything);
    const result = filterNavByPermissions(PRIMARY_NAV, hasAny, hasAll, true, true);

    expect(result.map((i) => i.key)).toEqual(PRIMARY_NAV.map((i) => i.key));
  });

  it('shows the platform entry only to platform-scope admins', () => {
    const { hasAny, hasAll } = predicates([]);
    // Not a platform admin: hidden even with a society.
    expect(
      filterNavByPermissions(PRIMARY_NAV, hasAny, hasAll, true, false).map((i) => i.key),
    ).not.toContain('platform');
    // Platform admin without a society: shown (platform admins have no society).
    expect(
      filterNavByPermissions(PRIMARY_NAV, hasAny, hasAll, false, true).map((i) => i.key),
    ).toContain('platform');
  });

  it('shows notifications to every society member without any permission', () => {
    const { hasAny, hasAll } = predicates([]);
    const result = filterNavByPermissions(PRIMARY_NAV, hasAny, hasAll, true);

    expect(result.map((i) => i.key)).toEqual(['overview', 'notifications', 'privacy', 'grievances']);
  });

  it('shows residents only with RESIDENT_MANAGE', () => {
    const without = predicates(['PROPERTY_STRUCTURE_MANAGE', 'FAMILY_MEMBER_MANAGE']);
    expect(filterNavByPermissions(PRIMARY_NAV, without.hasAny, without.hasAll, true).map((i) => i.key)).not.toContain(
      'residents',
    );

    const withIt = predicates(['RESIDENT_MANAGE']);
    expect(filterNavByPermissions(PRIMARY_NAV, withIt.hasAny, withIt.hasAll, true).map((i) => i.key)).toEqual([
      'overview',
      'residents',
      'notifications',
      'privacy',
      'grievances',
    ]);
  });

  it('shows announcements to society members with ANNOUNCEMENT_VIEW only', () => {
    const viewer = predicates(['ANNOUNCEMENT_VIEW']);
    expect(filterNavByPermissions(PRIMARY_NAV, viewer.hasAny, viewer.hasAll, true).map((i) => i.key)).toContain(
      'announcements',
    );
    expect(filterNavByPermissions(PRIMARY_NAV, viewer.hasAny, viewer.hasAll, false).map((i) => i.key)).not.toContain(
      'announcements',
    );
    const none = predicates([]);
    expect(filterNavByPermissions(PRIMARY_NAV, none.hasAny, none.hasAll, true).map((i) => i.key)).not.toContain(
      'announcements',
    );
  });

  it('shows maintenance to society members holding any maintenance permission', () => {
    for (const p of ['MAINTENANCE_REQUEST_RAISE', 'MAINTENANCE_REQUEST_ASSIGN', 'MAINTENANCE_REQUEST_UPDATE_STATUS']) {
      const one = predicates([p]);
      expect(filterNavByPermissions(PRIMARY_NAV, one.hasAny, one.hasAll, true).map((i) => i.key)).toContain('maintenance');
      expect(filterNavByPermissions(PRIMARY_NAV, one.hasAny, one.hasAll, false).map((i) => i.key)).not.toContain(
        'maintenance',
      );
    }
    const none = predicates(['ANNOUNCEMENT_VIEW']);
    expect(filterNavByPermissions(PRIMARY_NAV, none.hasAny, none.hasAll, true).map((i) => i.key)).not.toContain(
      'maintenance',
    );
  });

  it('gates billing entries by permission and society membership', () => {
    const keys = (perms: string[], inSociety = true): string[] => {
      const p = predicates(perms);
      return filterNavByPermissions(PRIMARY_NAV, p.hasAny, p.hasAll, inSociety).map((i) => i.key);
    };
    expect(keys(['CHARGE_RULE_CONFIGURE'])).toContain('charge-rules');
    expect(keys(['CHARGE_RULE_CONFIGURE'])).not.toContain('invoices');
    expect(keys(['DUES_VIEW'])).toEqual(expect.arrayContaining(['invoices', 'collection']));
    expect(keys(['INVOICE_GENERATE'])).toEqual(expect.arrayContaining(['invoices', 'collection']));
    expect(keys(['DUES_VIEW']) ).not.toContain('charge-rules');
    expect(keys(['DUES_VIEW', 'CHARGE_RULE_CONFIGURE'], false)).not.toContain('invoices');
  });

  it('gates facilities and bookings by a facility permission and society membership', () => {
    const keys = (perms: string[], inSociety = true): string[] => {
      const p = predicates(perms);
      return filterNavByPermissions(PRIMARY_NAV, p.hasAny, p.hasAll, inSociety).map((i) => i.key);
    };
    for (const perm of ['FACILITY_CONFIGURE', 'BOOKING_MANAGE', 'BOOKING_VIEW']) {
      expect(keys([perm])).toEqual(expect.arrayContaining(['facilities', 'bookings']));
      expect(keys([perm], false)).not.toContain('facilities');
      expect(keys([perm], false)).not.toContain('bookings');
    }
    expect(keys(['ANNOUNCEMENT_VIEW'])).not.toContain('facilities');
    expect(keys(['ANNOUNCEMENT_VIEW'])).not.toContain('bookings');
  });

  it('hides society-only items from platform-scope actors', () => {
    const everything = PRIMARY_NAV.flatMap((i) => i.requires ?? []);
    const { hasAny, hasAll } = predicates(everything);
    const result = filterNavByPermissions(PRIMARY_NAV, hasAny, hasAll, false);

    expect(result.map((i) => i.key)).not.toContain('notifications');
  });
});
