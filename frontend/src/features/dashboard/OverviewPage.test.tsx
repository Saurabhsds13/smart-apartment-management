import { screen, within } from '@testing-library/react';
import { describe, expect, it } from 'vitest';
import { renderWithProviders } from '@/features/property/test-utils';
import { OverviewPage } from './OverviewPage';

const society = { id: 's1', name: 'Green Acres' };

function shortcutTargets(): string[] {
  const list = screen.queryByRole('list', { name: 'Your shortcuts' });
  return list ? within(list).getAllByRole('link').map((l) => l.getAttribute('href') ?? '') : [];
}

describe('OverviewPage role-aware dashboard', () => {
  it('shows admin shortcuts for property, residents, and notifications', () => {
    renderWithProviders(<OverviewPage />, {
      permissions: ['PROPERTY_STRUCTURE_MANAGE', 'RESIDENT_MANAGE'],
      society,
    });

    expect(screen.getByText(/signed in to Green Acres/)).toBeInTheDocument();
    expect(shortcutTargets()).toEqual(['/buildings', '/residents', '/notifications']);
  });

  it('shows a resident only their notifications', () => {
    renderWithProviders(<OverviewPage />, { permissions: ['FAMILY_MEMBER_MANAGE'], society });

    expect(shortcutTargets()).toEqual(['/notifications']);
  });

  it('adds an announcements shortcut for society members with ANNOUNCEMENT_VIEW', () => {
    renderWithProviders(<OverviewPage />, { permissions: ['ANNOUNCEMENT_VIEW'], society });

    expect(shortcutTargets()).toEqual(['/notifications', '/announcements']);
  });

  it('adds a maintenance shortcut for society members with a maintenance permission', () => {
    renderWithProviders(<OverviewPage />, { permissions: ['MAINTENANCE_REQUEST_RAISE'], society });

    expect(shortcutTargets()).toEqual(['/notifications', '/maintenance']);
  });

  it('adds billing shortcuts by permission', () => {
    renderWithProviders(<OverviewPage />, { permissions: ['CHARGE_RULE_CONFIGURE', 'DUES_VIEW'], society });

    expect(shortcutTargets()).toEqual([
      '/notifications',
      '/billing/charge-rules',
      '/billing/invoices',
      '/billing/collection',
      '/billing/payments',
      '/billing/credits',
    ]);
  });

  it('shows a placeholder when nothing is available', () => {
    renderWithProviders(<OverviewPage />, { permissions: [] });

    expect(shortcutTargets()).toEqual([]);
    expect(screen.getByText(/services will appear here/)).toBeInTheDocument();
  });
});
