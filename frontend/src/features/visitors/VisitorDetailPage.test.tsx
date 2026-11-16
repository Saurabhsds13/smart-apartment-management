import { screen } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { afterEach, describe, expect, it, vi } from 'vitest';
import { renderWithProviders, stubFetch, type RecordedRequest } from '@/features/property/test-utils';
import type { VisitorRecord } from './api';
import { VisitorDetailPage } from './VisitorDetailPage';
import { aVisitor, society } from './test-fixtures';

type Responder = (req: RecordedRequest) => { status: number; body?: unknown } | undefined;

function stub(initial: VisitorRecord, onPost?: Responder) {
  let current = initial;
  return stubFetch((req) => {
    if (req.method === 'POST') {
      const custom = onPost?.(req);
      if (custom) return custom;
      current = { ...current, decision: (req.body as { decision: 'APPROVED' | 'DENIED' }).decision };
      return { status: 200, body: current };
    }
    if (req.url === `/api/v1/visitors/${initial.id}`) return { status: 200, body: current };
    if (req.url.startsWith('/api/v1/notifications')) return { status: 200, body: { unread: 0 } };
    return { status: 404 };
  });
}

function renderAs(permissions: string[]) {
  return renderWithProviders(<VisitorDetailPage />, {
    permissions,
    society,
    path: '/visitors/:visitorId',
    route: '/visitors/v1',
  });
}

const posts = (calls: RecordedRequest[]): RecordedRequest[] => calls.filter((c) => c.method === 'POST');

afterEach(() => {
  vi.unstubAllGlobals();
});

describe('VisitorDetailPage', () => {
  it('lets a resident approve a pending visit and shows the decision', async () => {
    const calls = stub(aVisitor());
    const user = userEvent.setup();
    renderAs(['VISIT_DECIDE']);

    expect(await screen.findByRole('heading', { name: 'Ramesh Courier' })).toBeInTheDocument();
    expect(screen.getByText('Pending')).toBeInTheDocument();
    await user.click(screen.getByRole('button', { name: 'Approve' }));

    expect(await screen.findByText(/Visit approved/)).toBeInTheDocument();
    expect(posts(calls)).toEqual([{ method: 'POST', url: '/api/v1/visitors/v1/decision', body: { decision: 'APPROVED' } }]);
    expect(await screen.findByText('Approved')).toBeInTheDocument();
    // Decided once: the buttons go away.
    expect(screen.queryByRole('button', { name: 'Approve' })).not.toBeInTheDocument();
    expect(screen.queryByRole('button', { name: 'Deny' })).not.toBeInTheDocument();
  });

  it('sends DENIED from Deny', async () => {
    const calls = stub(aVisitor());
    const user = userEvent.setup();
    renderAs(['VISIT_DECIDE']);

    await user.click(await screen.findByRole('button', { name: 'Deny' }));
    expect(await screen.findByText(/Visit denied/)).toBeInTheDocument();
    expect(posts(calls)[0]?.body).toEqual({ decision: 'DENIED' });
  });

  it('shows a 403 as an alert', async () => {
    stub(aVisitor(), () => ({ status: 403, body: { status: 403, title: 'Forbidden' } }));
    const user = userEvent.setup();
    renderAs(['VISIT_DECIDE']);

    await user.click(await screen.findByRole('button', { name: 'Approve' }));
    expect(await screen.findByText(/flat you are associated with/)).toBeInTheDocument();
  });

  it('shows a 409 as an alert and reloads the visit', async () => {
    const calls = stub(aVisitor(), () => ({
      status: 409,
      body: { status: 409, title: 'Conflict', detail: 'This visit has already been decided.' },
    }));
    const user = userEvent.setup();
    renderAs(['VISIT_DECIDE']);

    await user.click(await screen.findByRole('button', { name: 'Approve' }));
    expect(await screen.findByText(/already been decided\. The visit has been reloaded\./)).toBeInTheDocument();
    await vi.waitFor(() => expect(calls.filter((c) => c.method === 'GET' && c.url.endsWith('/v1')).length).toBeGreaterThan(1));
  });

  it('hides decision buttons when decided, exited, or without VISIT_DECIDE', async () => {
    stub(aVisitor({ decision: 'DENIED', decisionAt: '2024-05-01T04:40:00Z' }));
    const first = renderAs(['VISIT_DECIDE']);
    await screen.findByRole('heading', { name: 'Ramesh Courier' });
    expect(screen.queryByRole('button', { name: 'Approve' })).not.toBeInTheDocument();
    expect(screen.getByText('Denied')).toBeInTheDocument();
    first.unmount();

    stub(aVisitor({ status: 'EXITED', exitAt: '2024-05-01T06:30:00Z' }));
    const second = renderAs(['VISIT_DECIDE']);
    await screen.findByRole('heading', { name: 'Ramesh Courier' });
    expect(screen.queryByRole('button', { name: 'Approve' })).not.toBeInTheDocument();
    second.unmount();

    stub(aVisitor());
    renderAs(['VISITOR_LOG_VIEW']);
    await screen.findByRole('heading', { name: 'Ramesh Courier' });
    expect(screen.queryByRole('button', { name: 'Approve' })).not.toBeInTheDocument();
  });

  it('shows not-found for a record outside the resident\u2019s scope', async () => {
    stubFetch(() => ({ status: 404, body: { status: 404, title: 'Not Found' } }));
    renderAs(['VISIT_DECIDE']);
    expect(await screen.findByText('Visitor not found')).toBeInTheDocument();
  });
});
