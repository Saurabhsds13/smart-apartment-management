import { fireEvent, screen, waitFor, within } from '@testing-library/react';
import { afterEach, describe, expect, it, vi } from 'vitest';
import { renderWithProviders, stubFetch } from '@/features/property/test-utils';
import { PaymentsPage } from './PaymentsPage';
import { ReceiptViewPage } from './ReceiptViewPage';
import { aReceipt, aReceiptSummary, pageOf, society } from './test-fixtures';

afterEach(() => {
  vi.unstubAllGlobals();
});

describe('PaymentsPage list and gating', () => {
  it('lists receipts with reference, flat, amount, method text, and date (DUES_VIEW)', async () => {
    stubFetch((req) =>
      req.url.startsWith('/api/v1/payments') ? { status: 200, body: pageOf([aReceiptSummary()]) } : { status: 404 },
    );
    renderWithProviders(<PaymentsPage />, { permissions: ['DUES_VIEW'], society });

    const table = await screen.findByRole('table', { name: 'Recorded payments' });
    expect(within(table).getByRole('link', { name: 'UPI-12345' })).toHaveAttribute('href', '/billing/payments/p1');
    expect(table).toHaveTextContent('Tower A \u00B7 A-101');
    expect(table).toHaveTextContent('\u20B91,500.00');
    expect(table).toHaveTextContent('UPI');
    expect(table).toHaveTextContent('10 May 2024');
  });

  it('shows the record button only with PAYMENT_RECORD', async () => {
    stubFetch((req) =>
      req.url.startsWith('/api/v1/payments') ? { status: 200, body: pageOf([]) } : { status: 404 },
    );
    renderWithProviders(<PaymentsPage />, { permissions: ['PAYMENT_RECORD', 'DUES_VIEW'], society });

    expect(await screen.findByRole('button', { name: 'Record payment' })).toBeInTheDocument();
  });

  it('hides the record button for a dues-only viewer', async () => {
    stubFetch((req) =>
      req.url.startsWith('/api/v1/payments') ? { status: 200, body: pageOf([aReceiptSummary()]) } : { status: 404 },
    );
    renderWithProviders(<PaymentsPage />, { permissions: ['DUES_VIEW'], society });

    await screen.findByRole('table', { name: 'Recorded payments' });
    expect(screen.queryByRole('button', { name: 'Record payment' })).not.toBeInTheDocument();
  });

  it('makes no list request for a recorder without dues access', async () => {
    const calls = stubFetch(() => ({ status: 500 }));
    renderWithProviders(<PaymentsPage />, { permissions: ['PAYMENT_RECORD'], society });

    expect(await screen.findByRole('button', { name: 'Record payment' })).toBeInTheDocument();
    await waitFor(() => expect(calls).toHaveLength(0));
  });

  it('denies access with neither permission', () => {
    const calls = stubFetch(() => ({ status: 200 }));
    renderWithProviders(<PaymentsPage />, { permissions: [], society });

    expect(screen.getByText('No access to payments')).toBeInTheDocument();
    expect(calls).toHaveLength(0);
  });

  it('filters the list by received-date range', async () => {
    const calls = stubFetch((req) =>
      req.url.startsWith('/api/v1/payments') ? { status: 200, body: pageOf([aReceiptSummary()]) } : { status: 404 },
    );
    renderWithProviders(<PaymentsPage />, { permissions: ['DUES_VIEW'], society });
    await screen.findByRole('table', { name: 'Recorded payments' });

    fireEvent.change(screen.getByLabelText('From (received)'), { target: { value: '2024-05-01' } });
    fireEvent.change(screen.getByLabelText('To (received)'), { target: { value: '2024-05-31' } });

    await waitFor(() =>
      expect(
        calls.some((c) => c.url === '/api/v1/payments?from=2024-05-01&to=2024-05-31&page=0&size=20'),
      ).toBe(true),
    );
  });
});

describe('ReceiptViewPage', () => {
  it('renders the allocations, allocated/credited amounts, and a manual-verification note', async () => {
    stubFetch(() => ({ status: 200, body: aReceipt() }));
    renderWithProviders(<ReceiptViewPage />, {
      permissions: ['DUES_VIEW'],
      society,
      path: '/billing/payments/:receiptId',
      route: '/billing/payments/p1',
    });

    expect(await screen.findByText('Manual record')).toBeInTheDocument();
    expect(screen.getByText(/not verified by a bank or a payment gateway/i)).toBeInTheDocument();

    const table = await screen.findByRole('table', { name: 'How this receipt was applied to invoices' });
    const rows = within(table).getAllByRole('row');
    expect(rows[1]).toHaveTextContent('Apr 2024');
    expect(rows[1]).toHaveTextContent('\u20B91,000.00');
    expect(rows[2]).toHaveTextContent('May 2024');
    expect(rows[2]).toHaveTextContent('\u20B9400.00');
    expect(screen.getByText(/Applied: \u20B91,400.00/)).toBeInTheDocument();
    expect(screen.getByText(/Credited: \u20B9100.00/)).toBeInTheDocument();
  });

  it('shows a not-found state for a 404', async () => {
    stubFetch(() => ({ status: 404, body: { status: 404 } }));
    renderWithProviders(<ReceiptViewPage />, {
      permissions: ['DUES_VIEW'],
      society,
      path: '/billing/payments/:receiptId',
      route: '/billing/payments/missing',
    });

    expect(await screen.findByText('Receipt not found')).toBeInTheDocument();
  });

  it('denies access without DUES_VIEW', () => {
    const calls = stubFetch(() => ({ status: 200 }));
    renderWithProviders(<ReceiptViewPage />, {
      permissions: [],
      society,
      path: '/billing/payments/:receiptId',
      route: '/billing/payments/p1',
    });

    expect(screen.getByText('No access to receipts')).toBeInTheDocument();
    expect(calls).toHaveLength(0);
  });
});
