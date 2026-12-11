import { act, screen } from '@testing-library/react';
import type { ReactElement } from 'react';
import { afterEach, describe, expect, it, vi } from 'vitest';
import { renderWithProviders, stubFetch } from '@/features/property/test-utils';
import { AnnouncementsPage } from '@/features/announcements/AnnouncementsPage';
import { LoginPage } from '@/features/auth/LoginPage';
import { ChargeRulesPage } from '@/features/billing/ChargeRulesPage';
import { CollectionStatusPage } from '@/features/billing/CollectionStatusPage';
import { InvoicingPage } from '@/features/billing/InvoicingPage';
import { OverviewPage } from '@/features/dashboard/OverviewPage';
import { BookingsPage } from '@/features/facilities/BookingsPage';
import { FacilitiesPage } from '@/features/facilities/FacilitiesPage';
import { MaintenancePage } from '@/features/maintenance/MaintenancePage';
import { CreditsPage } from '@/features/payments/CreditsPage';
import { PaymentsPage } from '@/features/payments/PaymentsPage';
import { BuildingsPage } from '@/features/property/BuildingsPage';
import { ReportsPage } from '@/features/reports/ReportsPage';
import { ResidentsPage } from '@/features/residents/ResidentsPage';
import { VisitorLogPage } from '@/features/visitors/VisitorLogPage';
import { runAxe, summarizeViolations } from '@/test/axe';

/**
 * Automated axe sweep across the user-facing screens (Req 19.1, WCAG 2.2 AA).
 * Each screen is rendered in its empty-data state with broad permissions so
 * headings, forms, tables and action buttons are all present. Colour contrast
 * is covered by the browser scan in e2e/accessibility.spec.ts.
 */
afterEach(() => {
  vi.unstubAllGlobals();
});

const society = { id: 's1', name: 'Test Society' };
const permissions = [
  'ANNOUNCEMENT_PUBLISH',
  'ANNOUNCEMENT_VIEW',
  'BOOKING_APPROVE',
  'BOOKING_MANAGE',
  'CHARGE_RULE_CONFIGURE',
  'DUES_VIEW',
  'FAMILY_MEMBER_MANAGE',
  'INVOICE_GENERATE',
  'MAINTENANCE_REQUEST_RAISE',
  'PAYMENT_ADJUST',
  'PAYMENT_RECORD',
  'PROPERTY_STRUCTURE_MANAGE',
  'REPORT_GENERATE',
  'RESIDENT_MANAGE',
  'VISIT_DECIDE',
  'VISITOR_LOG_VIEW',
  'VISITOR_RECORD',
];

const emptyPage = { content: [], page: 0, size: 20, totalElements: 0, totalPages: 0 };

const screens: ReadonlyArray<readonly [string, ReactElement]> = [
  ['Overview', <OverviewPage />],
  ['Buildings', <BuildingsPage />],
  ['Residents', <ResidentsPage />],
  ['Announcements', <AnnouncementsPage />],
  ['Maintenance', <MaintenancePage />],
  ['Charge rules', <ChargeRulesPage />],
  ['Invoicing', <InvoicingPage />],
  ['Collection status', <CollectionStatusPage />],
  ['Payments', <PaymentsPage />],
  ['Credits', <CreditsPage />],
  ['Visitor log', <VisitorLogPage />],
  ['Facilities', <FacilitiesPage />],
  ['Bookings', <BookingsPage />],
  ['Reports', <ReportsPage />],
];

describe('accessibility sweep (axe, WCAG 2.2 AA)', () => {
  it.each(screens)('%s has no automated violations', async (_name, ui) => {
    stubFetch((req) => {
      if (req.url.includes('/collection-status')) {
        return {
          status: 200,
          body: {
            billingPeriod: '2024-05',
            totalInvoiced: '0',
            totalPaid: '0',
            totalOutstanding: '0',
            flats: emptyPage,
          },
        };
      }
      if (req.url.includes('/reports/financial')) {
        return {
          status: 200,
          body: { period: null, rows: [], totalInvoiced: '0', totalPaid: '0', totalOutstanding: '0' },
        };
      }
      if (req.url.includes('/reports/operational')) {
        return {
          status: 200,
          body: { visitorCount: 0, bookingsByStatus: {}, maintenanceByStatus: {} },
        };
      }
      return { status: 200, body: emptyPage };
    });
    const { container } = renderWithProviders(ui, { permissions, society });
    await screen.findAllByRole('heading');
    await act(async () => {
      await new Promise((resolve) => setTimeout(resolve, 50));
    });

    expect(summarizeViolations(await runAxe(container))).toEqual([]);
  });

  it('Login has no automated violations', async () => {
    stubFetch(() => ({ status: 200, body: {} }));
    const { container } = renderWithProviders(<LoginPage />);
    await screen.findAllByRole('heading');

    expect(summarizeViolations(await runAxe(container))).toEqual([]);
  });
});
