import { screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { afterEach, describe, expect, it, vi } from 'vitest';
import type { Role } from '@/lib';
import { renderWithProviders, stubFetch, type RecordedRequest } from '@/features/property/test-utils';
import type { MaintenanceRequest } from './api';
import { MaintenanceDetailPage } from './MaintenanceDetailPage';
import { STAFF_ID, aRequest, society } from './test-fixtures';

const MANAGER = {
  permissions: ['MAINTENANCE_REQUEST_RAISE', 'MAINTENANCE_REQUEST_ASSIGN', 'MAINTENANCE_REQUEST_UPDATE_STATUS'],
  roles: ['FACILITY_MANAGER'] as Role[],
  userId: 'manager-1',
};
const STAFF = {
  permissions: ['MAINTENANCE_REQUEST_ASSIGN', 'MAINTENANCE_REQUEST_UPDATE_STATUS'],
  roles: ['MAINTENANCE_STAFF'] as Role[],
  userId: STAFF_ID,
};
const RESIDENT = { permissions: ['MAINTENANCE_REQUEST_RAISE'], roles: ['OWNER'] as Role[], userId: 'resident-1' };

type Responder = (req: RecordedRequest) => { status: number; body?: unknown } | undefined;

/** Serves GET for the request (reflecting the latest successful write); `onPost` answers writes. */
function stub(initial: MaintenanceRequest, onPost?: Responder) {
  let current = initial;
  return stubFetch((req) => {
    if (req.method === 'POST') {
      const custom = onPost?.(req);
      if (custom) return custom;
      const body = req.body as { status?: MaintenanceRequest['status']; assigneeUserId?: string };
      current = req.url.endsWith('/assign')
        ? { ...current, status: 'ASSIGNED', assigneeUserId: body.assigneeUserId ?? null, assigneeName: 'Ravi Kumar' }
        : { ...current, status: body.status ?? current.status };
      return { status: 200, body: current };
    }
    if (req.url === `/api/v1/maintenance-requests/${initial.id}`) return { status: 200, body: current };
    if (req.url.startsWith('/api/v1/notifications')) return { status: 200, body: { unread: 0 } };
    return { status: 404 };
  });
}

function renderAs(who: typeof MANAGER) {
  return renderWithProviders(<MaintenanceDetailPage />, {
    ...who,
    society,
    path: '/maintenance/:requestId',
    route: '/maintenance/m1',
  });
}

const posts = (calls: RecordedRequest[]): RecordedRequest[] => calls.filter((c) => c.method === 'POST');

afterEach(() => {
  vi.unstubAllGlobals();
});

describe('MaintenanceDetailPage role-aware actions', () => {
  it('offers a manager Assign on an open request, but no status actions yet', async () => {
    stub(aRequest());
    renderAs(MANAGER);

    expect(await screen.findByRole('heading', { name: 'Tower A · Flat A-101' })).toBeInTheDocument();
    expect(screen.getByText('Kitchen tap is leaking.')).toBeInTheDocument();
    expect(screen.getByRole('button', { name: 'Assign' })).toBeInTheDocument();
    expect(screen.queryByRole('button', { name: 'Start work' })).not.toBeInTheDocument();
    expect(screen.queryByRole('button', { name: 'Mark resolved' })).not.toBeInTheDocument();
  });

  it('shows the requester no actions', async () => {
    stub(aRequest({ status: 'ASSIGNED', assigneeUserId: STAFF_ID, assigneeName: 'Ravi Kumar' }));
    renderAs(RESIDENT);

    await screen.findByRole('heading', { name: 'Tower A · Flat A-101' });
    expect(screen.queryByRole('button', { name: /Assign|Reassign/ })).not.toBeInTheDocument();
    expect(screen.queryByRole('button', { name: 'Start work' })).not.toBeInTheDocument();
  });

  it('lets the assigned staff member start work but never assign (Req 7.5)', async () => {
    const calls = stub(aRequest({ status: 'ASSIGNED', assigneeUserId: STAFF_ID, assigneeName: 'Ravi Kumar' }));
    const user = userEvent.setup();
    renderAs(STAFF);

    await user.click(await screen.findByRole('button', { name: 'Start work' }));
    expect(screen.queryByRole('button', { name: /Assign|Reassign/ })).not.toBeInTheDocument();

    expect(await screen.findByText('Work started.')).toBeInTheDocument();
    expect(posts(calls)).toEqual([
      { method: 'POST', url: '/api/v1/maintenance-requests/m1/status', body: { status: 'IN_PROGRESS' } },
    ]);
    expect(await screen.findByRole('button', { name: 'Mark resolved' })).toBeInTheDocument();
  });

  it('hides start/resolve from staff who are not the assignee', async () => {
    stub(aRequest({ status: 'ASSIGNED', assigneeUserId: 'someone-else', assigneeName: 'Other' }));
    renderAs(STAFF);

    await screen.findByRole('heading', { name: 'Tower A · Flat A-101' });
    expect(screen.queryByRole('button', { name: 'Start work' })).not.toBeInTheDocument();
  });

  it('resolves after confirmation and sends RESOLVED', async () => {
    const calls = stub(aRequest({ status: 'IN_PROGRESS', assigneeUserId: STAFF_ID, assigneeName: 'Ravi Kumar' }));
    const user = userEvent.setup();
    renderAs(MANAGER);

    await user.click(await screen.findByRole('button', { name: 'Mark resolved' }));
    const dialog = await screen.findByRole('dialog', { name: 'Mark this request resolved?' });
    expect(posts(calls)).toHaveLength(0);
    await user.click(within(dialog).getByRole('button', { name: 'Mark resolved' }));

    expect(await screen.findByText(/marked resolved/)).toBeInTheDocument();
    expect(posts(calls)).toEqual([
      { method: 'POST', url: '/api/v1/maintenance-requests/m1/status', body: { status: 'RESOLVED' } },
    ]);
    // Resolved is final: no more assignment or status actions.
    await waitFor(() => expect(screen.queryByRole('button', { name: 'Reassign' })).not.toBeInTheDocument());
    expect(screen.queryByRole('button', { name: 'Mark resolved' })).not.toBeInTheDocument();
  });

  it('shows a 409 conflict as a toast and reloads the request', async () => {
    const calls = stub(aRequest({ status: 'ASSIGNED', assigneeUserId: STAFF_ID }), () => ({
      status: 409,
      body: { status: 409, title: 'Conflict', detail: 'This status change is not permitted from the request\'s current status.' },
    }));
    const user = userEvent.setup();
    renderAs(STAFF);

    await user.click(await screen.findByRole('button', { name: 'Start work' }));

    expect(await screen.findByText(/not permitted from the request's current status\. The request has been reloaded\./)).toBeInTheDocument();
    await waitFor(() => expect(calls.filter((c) => c.method === 'GET' && c.url.endsWith('/m1')).length).toBeGreaterThan(1));
  });
});

describe('Assign dialog', () => {
  it('validates the staff id, then posts assigneeUserId', async () => {
    const calls = stub(aRequest());
    const user = userEvent.setup();
    renderAs(MANAGER);

    await user.click(await screen.findByRole('button', { name: 'Assign' }));
    const dialog = await screen.findByRole('dialog', { name: 'Assign request' });
    const input = within(dialog).getByLabelText(/^Staff member's user ID/);

    await user.type(input, 'not-a-uuid');
    await user.click(within(dialog).getByRole('button', { name: 'Assign' }));
    expect(await within(dialog).findByText(/Enter a valid user ID/)).toBeInTheDocument();
    expect(input).toHaveAttribute('aria-invalid', 'true');
    expect(posts(calls)).toHaveLength(0);

    await user.clear(input);
    await user.type(input, STAFF_ID);
    await user.click(within(dialog).getByRole('button', { name: 'Assign' }));

    expect(await screen.findByText('Assigned to Ravi Kumar.')).toBeInTheDocument();
    expect(posts(calls)).toEqual([
      { method: 'POST', url: '/api/v1/maintenance-requests/m1/assign', body: { assigneeUserId: STAFF_ID } },
    ]);
    expect(await screen.findByRole('button', { name: 'Reassign' })).toBeInTheDocument();
  });

  it('shows the not-maintenance-staff error on the field and a 403 as an alert', async () => {
    let attempt = 0;
    stub(aRequest(), () => {
      attempt += 1;
      return attempt === 1
        ? {
            status: 400,
            body: {
              status: 400,
              errors: [{ field: 'assigneeUserId', message: 'Requests can only be assigned to maintenance staff.' }],
            },
          }
        : { status: 403, body: { status: 403, title: 'Forbidden' } };
    });
    const user = userEvent.setup();
    renderAs(MANAGER);

    await user.click(await screen.findByRole('button', { name: 'Assign' }));
    const dialog = await screen.findByRole('dialog', { name: 'Assign request' });
    const input = within(dialog).getByLabelText(/^Staff member's user ID/);
    await user.type(input, STAFF_ID);
    await user.click(within(dialog).getByRole('button', { name: 'Assign' }));

    expect(await within(dialog).findByText('Requests can only be assigned to maintenance staff.')).toBeInTheDocument();
    expect(input).toHaveAttribute('aria-invalid', 'true');
    expect(within(dialog).queryByRole('alert')).not.toBeInTheDocument();

    await user.click(within(dialog).getByRole('button', { name: 'Assign' }));
    expect(await within(dialog).findByRole('alert')).toHaveTextContent(/not a member of your society/);
  });
});

describe('MaintenanceDetailPage attachments', () => {
  const attachment = { id: 'a1', fileId: 'f9', name: 'leak.png', contentType: 'image/png', sizeBytes: 2048, addedByUserId: 'resident-1' };

  it('lists attachments and offers Remove only to the adder or a manager', async () => {
    stub(aRequest({ attachments: [attachment] }));
    const view = renderAs(RESIDENT);
    expect(await screen.findByText('leak.png')).toBeInTheDocument();
    expect(screen.getByRole('button', { name: 'Download' })).toBeInTheDocument();
    expect(screen.getByRole('button', { name: 'Remove' })).toBeInTheDocument();
    view.unmount();
    stub(aRequest({ attachments: [{ ...attachment, addedByUserId: 'someone-else' }] }));
    renderAs(RESIDENT);
    await screen.findByText('leak.png');
    expect(screen.queryByRole('button', { name: 'Remove' })).not.toBeInTheDocument();
  });
});