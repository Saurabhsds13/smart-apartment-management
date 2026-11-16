import { screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { afterEach, describe, expect, it, vi } from 'vitest';
import { renderWithProviders, stubFetch, type RecordedRequest } from '@/features/property/test-utils';
import { RecordPaymentDialog } from './RecordPaymentDialog';
import { aReceipt, building, flat, pageOf, society } from './test-fixtures';

function stub(onPost: (req: RecordedRequest) => { status: number; body?: unknown }) {
  return stubFetch((req) => {
    if (req.url.startsWith('/api/v1/buildings/b1/flats')) return { status: 200, body: pageOf([flat]) };
    if (req.url.startsWith('/api/v1/buildings')) return { status: 200, body: pageOf([building]) };
    if (req.url === '/api/v1/payments' && req.method === 'POST') return onPost(req);
    return { status: 404 };
  });
}

async function fillForm(user: ReturnType<typeof userEvent.setup>, dialog: HTMLElement, reference = 'UPI-12345') {
  await within(dialog).findByRole('option', { name: 'Tower A' });
  await user.selectOptions(within(dialog).getByRole('combobox', { name: /^Building/ }), 'b1');
  await within(dialog).findByRole('option', { name: /A-101/ });
  await user.selectOptions(within(dialog).getByRole('combobox', { name: /^Flat/ }), 'f1');
  await user.type(within(dialog).getByLabelText(/^Payment reference/), reference);
  await user.type(within(dialog).getByLabelText(/^Amount/), '1500');
  const date = within(dialog).getByLabelText(/^Date received/);
  await user.clear(date);
  await user.type(date, '2024-05-10');
  await user.selectOptions(within(dialog).getByRole('combobox', { name: /^Method/ }), 'upi');
}

afterEach(() => {
  vi.unstubAllGlobals();
});

describe('RecordPaymentDialog', () => {
  it('posts the amount as a string, the method code, and omits invoiceIds, then confirms', async () => {
    const calls = stub(() => ({ status: 201, body: aReceipt() }));
    const user = userEvent.setup();
    renderWithProviders(<RecordPaymentDialog open onOpenChange={() => {}} />, {
      permissions: ['PAYMENT_RECORD', 'DUES_VIEW'],
      society,
    });

    const dialog = await screen.findByRole('dialog', { name: 'Record a payment' });
    await fillForm(user, dialog);
    await user.click(within(dialog).getByRole('button', { name: 'Record payment' }));

    await waitFor(() => expect(calls.some((c) => c.method === 'POST')).toBe(true));
    const post = calls.find((c) => c.method === 'POST')!;
    expect(post.url).toBe('/api/v1/payments');
    expect(post.body).toEqual({
      flatId: 'f1',
      externalReference: 'UPI-12345',
      amount: '1500.00',
      receivedOn: '2024-05-10',
      method: 'upi',
    });
    expect((post.body as Record<string, unknown>).invoiceIds).toBeUndefined();
    expect(await screen.findByText(/Payment recorded\./)).toBeInTheDocument();
  });

  it('shows a 409 duplicate reference inline on the reference field', async () => {
    stub(() => ({
      status: 409,
      body: { status: 409, detail: 'A payment with this reference has already been recorded.' },
    }));
    const user = userEvent.setup();
    renderWithProviders(<RecordPaymentDialog open onOpenChange={() => {}} />, {
      permissions: ['PAYMENT_RECORD'],
      society,
    });

    const dialog = await screen.findByRole('dialog', { name: 'Record a payment' });
    await fillForm(user, dialog, 'DUP-1');
    await user.click(within(dialog).getByRole('button', { name: 'Record payment' }));

    expect(
      await within(dialog).findByText('A payment with this reference has already been recorded.'),
    ).toBeInTheDocument();
    const reference = within(dialog).getByLabelText(/^Payment reference/);
    expect(reference).toHaveAttribute('aria-invalid', 'true');
  });

  it('maps a server field error onto its control', async () => {
    stub(() => ({
      status: 400,
      body: { status: 400, errors: [{ field: 'amount', message: 'The amount must be in whole paisa.' }] },
    }));
    const user = userEvent.setup();
    renderWithProviders(<RecordPaymentDialog open onOpenChange={() => {}} />, {
      permissions: ['PAYMENT_RECORD'],
      society,
    });

    const dialog = await screen.findByRole('dialog', { name: 'Record a payment' });
    await fillForm(user, dialog);
    await user.click(within(dialog).getByRole('button', { name: 'Record payment' }));

    expect(await within(dialog).findByText('The amount must be in whole paisa.')).toBeInTheDocument();
  });

  it('validates a required reference before posting', async () => {
    const calls = stub(() => ({ status: 201, body: aReceipt() }));
    const user = userEvent.setup();
    renderWithProviders(<RecordPaymentDialog open onOpenChange={() => {}} />, {
      permissions: ['PAYMENT_RECORD'],
      society,
    });

    const dialog = await screen.findByRole('dialog', { name: 'Record a payment' });
    await within(dialog).findByRole('option', { name: 'Tower A' });
    await user.selectOptions(within(dialog).getByRole('combobox', { name: /^Building/ }), 'b1');
    await within(dialog).findByRole('option', { name: /A-101/ });
    await user.selectOptions(within(dialog).getByRole('combobox', { name: /^Flat/ }), 'f1');
    await user.type(within(dialog).getByLabelText(/^Amount/), '1500');
    const date = within(dialog).getByLabelText(/^Date received/);
    await user.clear(date);
    await user.type(date, '2024-05-10');
    await user.click(within(dialog).getByRole('button', { name: 'Record payment' }));

    expect(await within(dialog).findByText('Enter the payment reference.')).toBeInTheDocument();
    expect(calls.some((c) => c.method === 'POST')).toBe(false);
  });
});
