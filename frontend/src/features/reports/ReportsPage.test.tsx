import { fireEvent, screen, waitFor, within } from '@testing-library/react';
import { afterEach, describe, expect, it, vi } from 'vitest';
import { renderWithProviders, stubFetch, type RecordedRequest } from '@/features/property/test-utils';
import { ReportsPage } from './ReportsPage';
import type { FinancialReport, OperationalReport } from './api';

afterEach(() => {
  vi.unstubAllGlobals();
});

const society = { id: 's1', name: 'Green Acres' };

function aFinancialReport(overrides: Partial<FinancialReport> = {}): FinancialReport {
  return {
    period: '2024-05',
    flatCount: 2,
    totalInvoiced: '2500000.00',
    totalPaid: '1000000.50',
    totalOutstanding: '1499999.50',
    rows: [
      {
        flatId: 'f1',
        flatIdentifier: 'A-101',
        buildingName: 'Tower A',
        invoiced: '2500000.00',
        paid: '1000000.50',
        outstanding: '1499999.50',
        invoiceCount: 1,
      },
      {
        flatId: 'f2',
        flatIdentifier: 'B-202',
        buildingName: 'Tower B',
        invoiced: '0.00',
        paid: '0.00',
        outstanding: '0.00',
        invoiceCount: 0,
      },
    ],
    ...overrides,
  };
}

function anOperationalReport(overrides: Partial<OperationalReport> = {}): OperationalReport {
  return {
    from: '2024-05-01',
    to: '2024-05-31',
    maintenanceByStatus: { OPEN: 3, RESOLVED: 2 },
    visitorCount: 7,
    bookingsByStatus: { CONFIRMED: 4, CANCELLED: 1 },
    ...overrides,
  };
}

interface StubOptions {
  financial?: FinancialReport;
  operational?: OperationalReport;
}

function stubReports(opts: StubOptions = {}): RecordedRequest[] {
  const financial = opts.financial ?? aFinancialReport();
  const operational = opts.operational ?? anOperationalReport();
  return stubFetch((req) => {
    if (req.url.startsWith('/api/v1/reports/financial')) {
      return { status: 200, body: financial };
    }
    if (req.url.startsWith('/api/v1/reports/operational')) {
      return { status: 200, body: operational };
    }
    return { status: 404 };
  });
}

describe('ReportsPage', () => {
  it('renders financial totals and per-flat rows with Indian-grouped INR (Req 14.1, 14.2)', async () => {
    stubReports();
    renderWithProviders(<ReportsPage />, { permissions: ['REPORT_GENERATE'], society });

    const totals = await screen.findByLabelText(/Society totals/);
    expect(within(totals).getByText('Total invoiced').nextElementSibling).toHaveTextContent('\u20B925,00,000.00');
    expect(within(totals).getByText('Total paid').nextElementSibling).toHaveTextContent('\u20B910,00,000.50');
    expect(within(totals).getByText('Total outstanding').nextElementSibling).toHaveTextContent('\u20B914,99,999.50');

    const table = await screen.findByRole('table', { name: /Financial report by flat/ });
    const rows = within(table).getAllByRole('row');
    expect(rows[1]).toHaveTextContent('A-101');
    expect(rows[1]).toHaveTextContent('Tower A');
    expect(rows[1]).toHaveTextContent('\u20B925,00,000.00');
    expect(rows[1]).toHaveTextContent('\u20B914,99,999.50');
  });

  it('sends the period filter to the financial endpoint', async () => {
    const calls = stubReports();
    renderWithProviders(<ReportsPage />, { permissions: ['REPORT_GENERATE'], society });
    await screen.findByRole('table', { name: /Financial report by flat/ });

    fireEvent.change(screen.getByLabelText('Billing month'), { target: { value: '2024-07' } });
    await waitFor(() =>
      expect(calls.some((c) => c.url === '/api/v1/reports/financial?period=2024-07')).toBe(true),
    );
  });

  it('requests all periods when the month is blank', async () => {
    const calls = stubReports();
    renderWithProviders(<ReportsPage />, { permissions: ['REPORT_GENERATE'], society });
    await screen.findByRole('table', { name: /Financial report by flat/ });

    expect(calls.some((c) => c.url === '/api/v1/reports/financial')).toBe(true);
  });

  it('sends the operational date range and renders the counts as text (Req 14.1, 19.1)', async () => {
    const calls = stubReports();
    renderWithProviders(<ReportsPage />, { permissions: ['REPORT_GENERATE'], society });

    const table = await screen.findByRole('table', { name: /Operational activity/ });
    expect(within(table).getByText('Visitors in range').nextElementSibling).toHaveTextContent('7');
    expect(within(table).getByText('Maintenance: Open').nextElementSibling).toHaveTextContent('3');
    expect(within(table).getByText('Maintenance: Resolved').nextElementSibling).toHaveTextContent('2');
    expect(within(table).getByText('Bookings: Confirmed').nextElementSibling).toHaveTextContent('4');
    expect(within(table).getByText('Bookings: Cancelled').nextElementSibling).toHaveTextContent('1');

    fireEvent.change(screen.getByLabelText('From (IST)'), { target: { value: '2024-05-01' } });
    fireEvent.change(screen.getByLabelText('To (IST)'), { target: { value: '2024-05-31' } });
    await waitFor(() =>
      expect(
        calls.some((c) => c.url === '/api/v1/reports/operational?from=2024-05-01&to=2024-05-31'),
      ).toBe(true),
    );
  });

  it('shows a zero-state, not an error, when the financial report has no rows (Req 14.5)', async () => {
    stubReports({
      financial: aFinancialReport({
        flatCount: 0,
        totalInvoiced: '0.00',
        totalPaid: '0.00',
        totalOutstanding: '0.00',
        rows: [],
      }),
    });
    renderWithProviders(<ReportsPage />, { permissions: ['REPORT_GENERATE'], society });

    expect(await screen.findByText(/No data for/)).toBeInTheDocument();
    // A zero-state, not the error state (Req 14.5).
    expect(screen.queryByText('We could not load the financial report.')).not.toBeInTheDocument();
    const totals = screen.getByLabelText(/Society totals/);
    expect(within(totals).getByText('Total invoiced').nextElementSibling).toHaveTextContent('\u20B90.00');
  });

  it('shows a zero-state for an empty operational range with all-zero counts (Req 14.5)', async () => {
    stubReports({
      operational: anOperationalReport({ maintenanceByStatus: {}, visitorCount: 0, bookingsByStatus: {} }),
    });
    renderWithProviders(<ReportsPage />, { permissions: ['REPORT_GENERATE'], society });

    expect(await screen.findByText('No data for this range')).toBeInTheDocument();
    const table = screen.getByRole('table', { name: /Operational activity/ });
    expect(within(table).getByText('Visitors in range').nextElementSibling).toHaveTextContent('0');
    expect(within(table).getByText('Maintenance: Open').nextElementSibling).toHaveTextContent('0');
  });

  it('offers CSV downloads pointing at the .csv endpoints with the current filters', async () => {
    stubReports();
    renderWithProviders(<ReportsPage />, { permissions: ['REPORT_GENERATE'], society });
    await screen.findByRole('table', { name: /Financial report by flat/ });

    fireEvent.change(screen.getByLabelText('Billing month'), { target: { value: '2024-07' } });

    const links = screen.getAllByRole('link', { name: 'Download CSV' });
    const hrefs = links.map((l) => l.getAttribute('href'));
    expect(hrefs).toContain('/api/v1/reports/financial.csv?period=2024-07');
    expect(hrefs.some((h) => h?.startsWith('/api/v1/reports/operational.csv?from=') && h.includes('to='))).toBe(true);
    for (const l of links) {
      expect(l).toHaveAttribute('download');
    }
  });

  it('denies access without REPORT_GENERATE and makes no request (Req 14.4, 17.1)', async () => {
    const calls = stubReports();
    renderWithProviders(<ReportsPage />, { permissions: ['DUES_VIEW'], society });

    expect(screen.getByText('No access to reports')).toBeInTheDocument();
    await waitFor(() => expect(calls).toHaveLength(0));
  });
});
