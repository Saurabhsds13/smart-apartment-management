import { fireEvent, screen, waitFor, within } from '@testing-library/react';
import { afterEach, describe, expect, it, vi } from 'vitest';
import { renderWithProviders, stubFetch } from '@/features/property/test-utils';
import { CollectionStatusPage } from './CollectionStatusPage';
import { aCollectionStatus, aFlatCollection, society } from './test-fixtures';

afterEach(() => {
  vi.unstubAllGlobals();
});

const flats = [
  aFlatCollection(),
  aFlatCollection({
    flatId: 'f2',
    flatIdentifier: 'B-202',
    invoiced: 0,
    paid: 0,
    outstanding: 0,
    invoiceCount: 0,
    status: 'NOT_BILLED',
  }),
];

function stubStatus() {
  return stubFetch((req) =>
    req.url.startsWith('/api/v1/collection-status')
      ? { status: 200, body: aCollectionStatus(flats) }
      : { status: 404 },
  );
}

describe('CollectionStatusPage', () => {
  it('renders totals and per-flat rows with Indian-grouped INR and status as text (Req 8.12, 19.1)', async () => {
    stubStatus();
    renderWithProviders(<CollectionStatusPage />, { permissions: ['DUES_VIEW'], society });

    expect(await screen.findByText('Total invoiced')).toBeInTheDocument();
    expect(screen.getByText('Total outstanding').nextElementSibling).toHaveTextContent('\u20B914,99,999.50');
    expect(screen.getByText('Total paid').nextElementSibling).toHaveTextContent('\u20B910,00,000.50');
    expect(screen.getByText('Total invoiced').nextElementSibling).toHaveTextContent('\u20B925,00,000.00');

    const table = screen.getByRole('table');
    const rows = within(table).getAllByRole('row');
    expect(rows[1]).toHaveTextContent('Tower A \u00B7 A-101');
    expect(rows[1]).toHaveTextContent('Partially paid');
    expect(rows[1]).toHaveTextContent('\u20B925,00,000.00');
    expect(rows[1]).toHaveTextContent('\u20B914,99,999.50');
    expect(rows[2]).toHaveTextContent('Not billed');
    expect(rows[2]).toHaveTextContent('\u20B90.00');
  });

  it('links only billed flats to their invoices', async () => {
    stubStatus();
    renderWithProviders(<CollectionStatusPage />, { permissions: ['DUES_VIEW'], society });

    const link = await screen.findByRole('link', { name: 'Tower A \u00B7 A-101' });
    expect(link).toHaveAttribute('href', '/billing/invoices?flatId=f1');
    expect(screen.queryByRole('link', { name: /B-202/ })).not.toBeInTheDocument();
  });

  it('sends the period filter and the search text', async () => {
    const calls = stubStatus();
    renderWithProviders(<CollectionStatusPage />, { permissions: ['DUES_VIEW'], society });
    await screen.findByRole('table');

    fireEvent.change(screen.getByLabelText('Billing month'), { target: { value: '2024-05' } });
    await waitFor(() => expect(calls.some((c) => c.url === '/api/v1/collection-status?period=2024-05&page=0&size=20')).toBe(true));

    fireEvent.change(screen.getByLabelText('Search flats'), { target: { value: 'A-1' } });
    await waitFor(
      () => expect(calls.some((c) => c.url === '/api/v1/collection-status?period=2024-05&q=A-1&page=0&size=20')).toBe(true),
      { timeout: 2000 },
    );
  });

  it('denies access without DUES_VIEW and makes no request', async () => {
    const calls = stubStatus();
    renderWithProviders(<CollectionStatusPage />, { permissions: ['INVOICE_GENERATE'], society });

    expect(screen.getByText('No access to collection status')).toBeInTheDocument();
    await waitFor(() => expect(calls).toHaveLength(0));
  });
});
