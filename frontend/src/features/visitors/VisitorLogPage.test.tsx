import { screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { afterEach, describe, expect, it, vi } from 'vitest';
import { renderWithProviders, stubFetch, type RecordedRequest } from '@/features/property/test-utils';
import { VisitorLogPage } from './VisitorLogPage';
import { aVisitor, pageOf, society } from './test-fixtures';

const GUARD = { permissions: ['VISITOR_RECORD', 'VISITOR_LOG_VIEW'], society };

const buildings = pageOf([{ id: 'b1', name: 'Tower A', wing: null, flatCount: 1, createdAt: '2024-01-01T00:00:00Z' }]);
const flats = pageOf([{ id: 'f1', buildingId: 'b1', buildingName: 'Tower A', identifier: 'A-101', floor: 1, areaSqFt: null }]);

const records = [
  aVisitor(),
  aVisitor({
    id: 'v2',
    visitorName: 'Meena Guest',
    flatId: null,
    flatIdentifier: null,
    buildingName: null,
    status: 'EXITED',
    exitAt: '2024-05-01T06:30:00Z',
    decision: 'APPROVED',
    decisionAt: '2024-05-01T04:40:00Z',
  }),
];

type Responder = (req: RecordedRequest) => { status: number; body?: unknown } | undefined;

function stub(onPost?: Responder) {
  return stubFetch((req) => {
    if (req.method === 'POST') return onPost?.(req) ?? { status: 201, body: aVisitor() };
    if (req.url.startsWith('/api/v1/visitors')) {
      const status = new URL(req.url, 'http://x').searchParams.get('status');
      return { status: 200, body: pageOf(status ? records.filter((r) => r.status === status) : records) };
    }
    if (req.url.startsWith('/api/v1/buildings/b1/flats')) return { status: 200, body: flats };
    if (req.url.startsWith('/api/v1/buildings')) return { status: 200, body: buildings };
    if (req.url.startsWith('/api/v1/notifications')) return { status: 200, body: { unread: 0 } };
    return { status: 404 };
  });
}

const posts = (calls: RecordedRequest[]): RecordedRequest[] => calls.filter((c) => c.method === 'POST');

afterEach(() => {
  vi.unstubAllGlobals();
});

describe('VisitorLogPage', () => {
  it('lists visitors with location, status, IST times and decision as text', async () => {
    stub();
    renderWithProviders(<VisitorLogPage />, GUARD);

    const table = await screen.findByRole('table', { name: 'Visitor log' });
    const rows = within(table).getAllByRole('row');
    expect(rows).toHaveLength(3);
    expect(within(rows[1]!).getByRole('link', { name: 'Ramesh Courier' })).toHaveAttribute('href', '/visitors/v1');
    expect(rows[1]).toHaveTextContent('Tower A \u00B7 Flat A-101');
    expect(rows[1]).toHaveTextContent('Inside');
    expect(rows[1]).toHaveTextContent('Pending');
    // 04:30 UTC is 10:00 IST.
    expect(rows[1]).toHaveTextContent(/May 2024.*10:00/i);
    expect(rows[2]).toHaveTextContent('Common area');
    expect(rows[2]).toHaveTextContent('Exited');
    expect(rows[2]).toHaveTextContent('Approved');
    // Exit is only offered for visitors still inside.
    expect(within(rows[1]!).getByRole('button', { name: 'Record exit for Ramesh Courier' })).toBeInTheDocument();
    expect(within(rows[2]!).queryByRole('button')).not.toBeInTheDocument();
  });

  it('requests the chosen status and marks the filter pressed', async () => {
    const calls = stub();
    const user = userEvent.setup();
    renderWithProviders(<VisitorLogPage />, GUARD);

    await screen.findByRole('table', { name: 'Visitor log' });
    expect(calls[0]?.url).toBe('/api/v1/visitors?page=0&size=20');

    const group = screen.getByRole('group', { name: 'Filter by status' });
    await user.click(within(group).getByRole('button', { name: 'Inside' }));

    await screen.findByRole('table', { name: 'Inside visitors' });
    expect(calls.some((c) => c.url === '/api/v1/visitors?status=INSIDE&page=0&size=20')).toBe(true);
    expect(within(group).getByRole('button', { name: 'Inside' })).toHaveAttribute('aria-pressed', 'true');
    expect(within(group).getByRole('button', { name: 'All' })).toHaveAttribute('aria-pressed', 'false');
  });

  it('confirms before recording an exit, then posts it', async () => {
    const calls = stub(() => ({ status: 200, body: aVisitor({ status: 'EXITED', exitAt: '2024-05-01T06:30:00Z' }) }));
    const user = userEvent.setup();
    renderWithProviders(<VisitorLogPage />, GUARD);

    await user.click(await screen.findByRole('button', { name: 'Record exit for Ramesh Courier' }));
    const dialog = await screen.findByRole('dialog', { name: "Record this visitor's exit?" });
    expect(posts(calls)).toHaveLength(0);
    await user.click(within(dialog).getByRole('button', { name: 'Record exit' }));

    expect(await screen.findByText('Exit recorded for Ramesh Courier.')).toBeInTheDocument();
    expect(posts(calls)).toEqual([{ method: 'POST', url: '/api/v1/visitors/v1/exit', body: undefined }]);
  });

  it('shows a 409 on exit as a toast', async () => {
    stub(() => ({ status: 409, body: { status: 409, title: 'Conflict', detail: 'The visitor has already exited.' } }));
    const user = userEvent.setup();
    renderWithProviders(<VisitorLogPage />, GUARD);

    await user.click(await screen.findByRole('button', { name: 'Record exit for Ramesh Courier' }));
    const dialog = await screen.findByRole('dialog');
    await user.click(within(dialog).getByRole('button', { name: 'Record exit' }));

    expect(await screen.findByText('The visitor has already exited.')).toBeInTheDocument();
  });

  it('hides recording controls without VISITOR_RECORD', async () => {
    stub();
    renderWithProviders(<VisitorLogPage />, { permissions: ['VISITOR_LOG_VIEW'], society });

    await screen.findByRole('table', { name: 'Visitor log' });
    expect(screen.queryByRole('button', { name: 'Record entry' })).not.toBeInTheDocument();
    expect(screen.queryByRole('button', { name: /Record exit/ })).not.toBeInTheDocument();
  });

  it('without VISITOR_LOG_VIEW shows no log and makes no list request', async () => {
    const calls = stub();
    renderWithProviders(<VisitorLogPage />, { permissions: ['VISITOR_RECORD'], society });

    expect(screen.getByText('No access to the visitor log')).toBeInTheDocument();
    expect(screen.getByRole('button', { name: 'Record entry' })).toBeInTheDocument();
    await waitFor(() => expect(calls.filter((c) => c.url.startsWith('/api/v1/visitors'))).toHaveLength(0));
  });
});

describe('RecordEntryDialog', () => {
  it('blocks a blank name and an over-long contact with associated errors (Req 19.4)', async () => {
    const calls = stub();
    const user = userEvent.setup();
    renderWithProviders(<VisitorLogPage />, GUARD);

    await user.click(await screen.findByRole('button', { name: 'Record entry' }));
    const dialog = await screen.findByRole('dialog', { name: 'Record visitor entry' });
    await user.click(within(dialog).getByRole('radio', { name: /Common area/ }));
    await user.type(within(dialog).getByLabelText(/^Contact/), '1'.repeat(21));
    await user.click(within(dialog).getByRole('button', { name: 'Record entry' }));

    const name = within(dialog).getByLabelText(/^Visitor name/);
    expect(await within(dialog).findByText('Enter the visitor\u2019s name.')).toBeInTheDocument();
    expect(name).toHaveAttribute('aria-invalid', 'true');
    expect(within(dialog).getByText('Use 20 characters or fewer.')).toBeInTheDocument();
    expect(within(dialog).getByLabelText(/^Contact/)).toHaveAttribute('aria-invalid', 'true');
    expect(posts(calls)).toHaveLength(0);
  });

  it('posts a common-area entry with flatId null and a null blank contact', async () => {
    const calls = stub();
    const user = userEvent.setup();
    renderWithProviders(<VisitorLogPage />, GUARD);

    await user.click(await screen.findByRole('button', { name: 'Record entry' }));
    const dialog = await screen.findByRole('dialog', { name: 'Record visitor entry' });
    await user.click(within(dialog).getByRole('radio', { name: /Common area/ }));
    await user.type(within(dialog).getByLabelText(/^Visitor name/), '  Sunil Plumber ');
    await user.click(within(dialog).getByRole('button', { name: 'Record entry' }));

    await waitFor(() => expect(posts(calls)).toHaveLength(1));
    expect(posts(calls)[0]).toEqual({
      method: 'POST',
      url: '/api/v1/visitors',
      body: { visitorName: 'Sunil Plumber', contact: null, flatId: null },
    });
    expect(await screen.findByText(/Entry recorded for/)).toBeInTheDocument();
  });

  it('requires a flat for a flat visit and posts the chosen flat with the contact', async () => {
    const calls = stub();
    const user = userEvent.setup();
    renderWithProviders(<VisitorLogPage />, GUARD);

    await user.click(await screen.findByRole('button', { name: 'Record entry' }));
    const dialog = await screen.findByRole('dialog', { name: 'Record visitor entry' });
    await user.type(within(dialog).getByLabelText(/^Visitor name/), 'Ramesh');
    await user.type(within(dialog).getByLabelText(/^Contact/), '9876543210');
    await user.click(within(dialog).getByRole('button', { name: 'Record entry' }));
    expect(await within(dialog).findByText('Choose a building.')).toBeInTheDocument();
    expect(posts(calls)).toHaveLength(0);

    await within(dialog).findByRole('option', { name: 'Tower A' });
    await user.selectOptions(within(dialog).getByRole('combobox', { name: /^Building/ }), 'b1');
    await within(dialog).findByRole('option', { name: 'A-101 \u00B7 Floor 1' });
    await user.selectOptions(within(dialog).getByRole('combobox', { name: /^Flat/ }), 'f1');
    await user.click(within(dialog).getByRole('button', { name: 'Record entry' }));

    await waitFor(() => expect(posts(calls)).toHaveLength(1));
    expect(posts(calls)[0]?.body).toEqual({ visitorName: 'Ramesh', contact: '9876543210', flatId: 'f1' });
  });
});
