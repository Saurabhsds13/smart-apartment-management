import { fireEvent, screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { afterEach, describe, expect, it, vi } from 'vitest';
import { renderWithProviders, stubFetch, type RecordedRequest } from '@/features/property/test-utils';
import type { InvoiceRunResult } from './api';
import { InvoiceDetailPage } from './InvoiceDetailPage';
import { InvoicingPage } from './InvoicingPage';
import { anInvoice, anInvoiceSummary, pageOf, society } from './test-fixtures';

afterEach(() => {
  vi.unstubAllGlobals();
});

const generated: InvoiceRunResult = {
  billingPeriod: '2024-05',
  outcome: 'GENERATED',
  flatCount: 12,
  invoiceCount: 12,
  totalAmount: 1800000,
  skippedFlats: [{ flatId: 'f9', flatIdentifier: 'C-9', reason: 'NO_CHARGE_RULE_IN_EFFECT' }],
};

function stubApi(run: (req: RecordedRequest) => { status: number; body?: unknown }) {
  return stubFetch((req) => {
    if (req.url.startsWith('/api/v1/invoice-runs')) return run(req);
    if (req.url.startsWith('/api/v1/invoices')) return { status: 200, body: pageOf([anInvoiceSummary()]) };
    return { status: 404 };
  });
}

/** The ARIA live region (role=status or alert) that contains a node. */
function liveRegion(node: HTMLElement, role: 'status' | 'alert'): HTMLElement {
  const region = node.closest<HTMLElement>(`[role="${role}"]`);
  if (!region) throw new Error(`Expected a role=${role} region around the text`);
  return region;
}

async function runInvoicing(month = '2024-05') {
  const user = userEvent.setup();
  const input = screen.getByLabelText('Billing month', { selector: 'form input' });
  fireEvent.change(input, { target: { value: month } });
  await user.click(screen.getByRole('button', { name: 'Run invoicing' }));
  const dialog = await screen.findByRole('dialog', { name: /Run invoicing for/ });
  return { user, dialog };
}

describe('InvoicingPage run form', () => {
  it('warns that a run cannot be redone, then posts the period and summarizes the result', async () => {
    const calls = stubApi(() => ({ status: 201, body: generated }));
    renderWithProviders(<InvoicingPage />, { permissions: ['INVOICE_GENERATE', 'DUES_VIEW'], society });

    const { user, dialog } = await runInvoicing();
    expect(dialog).toHaveTextContent('Run invoicing for May 2024?');
    expect(dialog).toHaveTextContent(/cannot be undone/);
    expect(calls.some((c) => c.method === 'POST')).toBe(false);

    await user.click(within(dialog).getByRole('button', { name: 'Run invoicing' }));

    const status = liveRegion(await screen.findByText('May 2024: Invoices generated'), 'status');
    expect(status).toHaveTextContent('12 invoice(s) raised across 12 flat(s), totalling \u20B918,00,000.00.');
    expect(status).toHaveTextContent('Skipped (no charge rule in effect): C-9.');
    const post = calls.find((c) => c.method === 'POST');
    expect(post?.url).toBe('/api/v1/invoice-runs');
    expect(post?.body).toEqual({ billingPeriod: '2024-05' });
  });

  it('reports a run with no applicable flats as a warning', async () => {
    stubApi(() => ({
      status: 200,
      body: { ...generated, outcome: 'NO_APPLICABLE_FLATS', flatCount: 0, invoiceCount: 0, totalAmount: 0, skippedFlats: [] },
    }));
    renderWithProviders(<InvoicingPage />, { permissions: ['INVOICE_GENERATE'], society });

    const { user, dialog } = await runInvoicing();
    await user.click(within(dialog).getByRole('button', { name: 'Run invoicing' }));

    const status = liveRegion(await screen.findByText('May 2024: No applicable flats'), 'status');
    expect(status).toHaveTextContent('No flats had a charge rule in effect');
  });

  it('announces a 409 already-billed conflict in an alert', async () => {
    stubApi(() => ({
      status: 409,
      body: { status: 409, detail: 'Invoices for 2024-05 have already been generated.' },
    }));
    renderWithProviders(<InvoicingPage />, { permissions: ['INVOICE_GENERATE'], society });

    const { user, dialog } = await runInvoicing();
    await user.click(within(dialog).getByRole('button', { name: 'Run invoicing' }));

    const alert = liveRegion(await screen.findByText('Invoice run failed'), 'alert');
    expect(alert).toHaveTextContent('Invoices for 2024-05 have already been generated.');
  });

  it('announces a 400 missing-area error in an alert', async () => {
    stubApi(() => ({
      status: 400,
      body: { status: 400, detail: 'Flats without an area cannot be billed by area: A-101, A-102.' },
    }));
    renderWithProviders(<InvoicingPage />, { permissions: ['INVOICE_GENERATE'], society });

    const { user, dialog } = await runInvoicing();
    await user.click(within(dialog).getByRole('button', { name: 'Run invoicing' }));

    const alert = liveRegion(await screen.findByText('Invoice run failed'), 'alert');
    expect(alert).toHaveTextContent('Flats without an area cannot be billed by area: A-101, A-102.');
  });

  it('rejects an empty month without opening the confirmation', async () => {
    const calls = stubApi(() => ({ status: 201, body: generated }));
    const user = userEvent.setup();
    renderWithProviders(<InvoicingPage />, { permissions: ['INVOICE_GENERATE'], society });

    fireEvent.change(screen.getByLabelText('Billing month', { selector: 'form input' }), { target: { value: '' } });
    await user.click(screen.getByRole('button', { name: 'Run invoicing' }));

    expect(await screen.findByText('Choose a billing month.')).toBeInTheDocument();
    expect(screen.queryByRole('dialog')).not.toBeInTheDocument();
    expect(calls.some((c) => c.method === 'POST')).toBe(false);
  });
});

describe('InvoicingPage permissions and list', () => {
  it('hides the run form without INVOICE_GENERATE and lists invoices with DUES_VIEW', async () => {
    stubApi(() => ({ status: 500 }));
    renderWithProviders(<InvoicingPage />, { permissions: ['DUES_VIEW'], society });

    const table = await screen.findByRole('table', { name: 'Invoices' });
    expect(within(table).getByRole('link', { name: 'Tower A \u00B7 A-101' })).toHaveAttribute('href', '/billing/invoices/i1');
    expect(table).toHaveTextContent('\u20B91,500.00');
    expect(table).toHaveTextContent('Issued');
    expect(table).toHaveTextContent('May 2024');
    expect(screen.queryByRole('button', { name: 'Run invoicing' })).not.toBeInTheDocument();
  });

  it('shows the run form but makes no list request with only INVOICE_GENERATE', async () => {
    const calls = stubApi(() => ({ status: 500 }));
    renderWithProviders(<InvoicingPage />, { permissions: ['INVOICE_GENERATE'], society });

    expect(screen.getByRole('button', { name: 'Run invoicing' })).toBeInTheDocument();
    await waitFor(() => expect(calls).toHaveLength(0));
  });

  it('denies access with neither permission', () => {
    const calls = stubApi(() => ({ status: 200 }));
    renderWithProviders(<InvoicingPage />, { permissions: [], society });

    expect(screen.getByText('No access to invoicing')).toBeInTheDocument();
    expect(calls).toHaveLength(0);
  });

  it('filters the list by billing month', async () => {
    const calls = stubApi(() => ({ status: 500 }));
    renderWithProviders(<InvoicingPage />, { permissions: ['DUES_VIEW'], society });
    await screen.findByRole('table', { name: 'Invoices' });

    fireEvent.change(screen.getByLabelText('Billing month'), { target: { value: '2024-04' } });

    await waitFor(() => expect(calls.some((c) => c.url === '/api/v1/invoices?period=2024-04&page=0&size=20')).toBe(true));
  });
});

describe('InvoiceDetailPage', () => {
  it('labels deductions in text and shows the total', async () => {
    stubFetch(() => ({ status: 200, body: anInvoice({ total: 1500 }) }));
    renderWithProviders(<InvoiceDetailPage />, {
      permissions: ['DUES_VIEW'],
      society,
      path: '/billing/invoices/:invoiceId',
      route: '/billing/invoices/i1',
    });

    const table = await screen.findByRole('table', { name: 'Invoice lines' });
    const rows = within(table).getAllByRole('row');
    expect(rows[1]).toHaveTextContent('Charge');
    expect(rows[1]).toHaveTextContent('\u20B92,000.00');
    expect(rows[2]).toHaveTextContent('Discount (deducted)');
    expect(rows[2]).toHaveTextContent('\u2212\u20B9500.00');
    expect(screen.getByText('Total: \u20B91,500.00')).toBeInTheDocument();
  });
});
