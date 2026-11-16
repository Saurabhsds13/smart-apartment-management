import { screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { afterEach, describe, expect, it, vi } from 'vitest';
import { renderWithProviders, stubFetch, type RecordedRequest } from '@/features/property/test-utils';
import { CreditsPage } from './CreditsPage';
import { aCredit, aCreditAllocationResult, pageOf, society } from './test-fixtures';

function stub(onAllocate?: (req: RecordedRequest) => { status: number; body?: unknown }) {
  return stubFetch((req) => {
    if (req.url === '/api/v1/credits/allocate' && req.method === 'POST') {
      return onAllocate ? onAllocate(req) : { status: 200, body: aCreditAllocationResult() };
    }
    if (req.url.startsWith('/api/v1/credits')) return { status: 200, body: pageOf([aCredit()]) };
    return { status: 404 };
  });
}

afterEach(() => {
  vi.unstubAllGlobals();
});

describe('CreditsPage', () => {
  it('lists credit balances for a dues viewer and hides the allocate button without PAYMENT_ADJUST', async () => {
    stub();
    renderWithProviders(<CreditsPage />, { permissions: ['DUES_VIEW'], society });

    const table = await screen.findByRole('table', { name: 'Account credit by flat' });
    expect(table).toHaveTextContent('Tower A \u00B7 A-101');
    expect(table).toHaveTextContent('\u20B9100.00');
    expect(screen.queryByRole('button', { name: 'Allocate credit' })).not.toBeInTheDocument();
  });

  it('allocates a flat\u2019s credit and shows the per-invoice result (PAYMENT_ADJUST)', async () => {
    const calls = stub(() => ({ status: 200, body: aCreditAllocationResult() }));
    const user = userEvent.setup();
    renderWithProviders(<CreditsPage />, { permissions: ['DUES_VIEW', 'PAYMENT_ADJUST'], society });

    await screen.findByRole('table', { name: 'Account credit by flat' });
    await user.click(screen.getByRole('button', { name: 'Allocate credit' }));

    const dialog = await screen.findByRole('dialog', { name: 'Allocate account credit' });
    await user.click(within(dialog).getByRole('button', { name: 'Allocate credit' }));

    await waitFor(() => expect(calls.some((c) => c.method === 'POST')).toBe(true));
    const post = calls.find((c) => c.method === 'POST')!;
    expect(post.url).toBe('/api/v1/credits/allocate');
    expect(post.body).toEqual({ flatId: 'f1' });

    expect(await within(dialog).findByText('Credit allocated')).toBeInTheDocument();
    const resultTable = await within(dialog).findByRole('table', { name: 'Credit applied to invoices' });
    expect(resultTable).toHaveTextContent('Jun 2024');
    expect(resultTable).toHaveTextContent('\u20B980.00');
    expect(within(dialog).getByText(/Remaining balance: \u20B920.00/)).toBeInTheDocument();
  });

  it('shows a 409 conflict when there is nothing to allocate', async () => {
    const user = userEvent.setup();
    stub(() => ({ status: 409, body: { status: 409, detail: 'The flat has no unallocated credit to allocate.' } }));
    renderWithProviders(<CreditsPage />, { permissions: ['DUES_VIEW', 'PAYMENT_ADJUST'], society });

    await screen.findByRole('table', { name: 'Account credit by flat' });
    await user.click(screen.getByRole('button', { name: 'Allocate credit' }));
    const dialog = await screen.findByRole('dialog', { name: 'Allocate account credit' });
    await user.click(within(dialog).getByRole('button', { name: 'Allocate credit' }));

    expect(await within(dialog).findByText('The flat has no unallocated credit to allocate.')).toBeInTheDocument();
  });

  it('denies access without DUES_VIEW', () => {
    const calls = stub();
    renderWithProviders(<CreditsPage />, { permissions: ['PAYMENT_ADJUST'], society });

    expect(screen.getByText('No access to account credit')).toBeInTheDocument();
    expect(calls).toHaveLength(0);
  });
});
