import { screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { afterEach, describe, expect, it, vi } from 'vitest';
import { renderWithProviders, stubFetch } from '@/features/property/test-utils';
import { MaintenancePage } from './MaintenancePage';
import { aRequest, pageOf, society } from './test-fixtures';

const requests = [
  aRequest(),
  aRequest({
    id: 'm2',
    flatId: null,
    flatIdentifier: null,
    buildingName: null,
    commonArea: true,
    description: 'Lobby light flickers.',
    status: 'IN_PROGRESS',
    assigneeUserId: 'staff-1',
    assigneeName: 'Ravi Kumar',
  }),
];

function stubList() {
  return stubFetch((req) => {
    if (req.url.startsWith('/api/v1/maintenance-requests')) {
      const status = new URL(req.url, 'http://x').searchParams.get('status');
      return { status: 200, body: pageOf(status ? requests.filter((r) => r.status === status) : requests) };
    }
    if (req.url.startsWith('/api/v1/buildings')) return { status: 200, body: pageOf([]) };
    return { status: 404 };
  });
}

afterEach(() => {
  vi.unstubAllGlobals();
});

describe('MaintenancePage', () => {
  it('lists requests with status in text, location, requester, assignee, and IST time (Req 7.1, 19.1)', async () => {
    stubList();
    renderWithProviders(<MaintenancePage />, { permissions: ['MAINTENANCE_REQUEST_RAISE'], society });

    const list = await screen.findByRole('list', { name: 'Maintenance requests' });
    const items = within(list).getAllByRole('listitem');
    expect(items).toHaveLength(2);
    expect(within(items[0]!).getByRole('link', { name: 'Tower A · Flat A-101' })).toHaveAttribute('href', '/maintenance/m1');
    expect(items[0]).toHaveTextContent('Status: Open');
    expect(items[0]).toHaveTextContent('Raised by: Asha Rao');
    expect(items[0]).toHaveTextContent('Assigned to: Not assigned');
    // 04:30 UTC is 10:00 IST.
    expect(items[0]).toHaveTextContent(/May 2024.*10:00/i);
    expect(within(items[1]!).getByRole('link', { name: 'Common area' })).toBeInTheDocument();
    expect(items[1]).toHaveTextContent('Status: In progress');
    expect(items[1]).toHaveTextContent('Assigned to: Ravi Kumar');
  });

  it('requests the chosen status and marks the filter pressed', async () => {
    const calls = stubList();
    const user = userEvent.setup();
    renderWithProviders(<MaintenancePage />, { permissions: ['MAINTENANCE_REQUEST_RAISE'], society });

    await screen.findByRole('list', { name: 'Maintenance requests' });
    expect(calls[0]?.url).toBe('/api/v1/maintenance-requests?page=0&size=20');

    const group = screen.getByRole('group', { name: 'Filter by status' });
    await user.click(within(group).getByRole('button', { name: 'In progress' }));

    await screen.findByRole('list', { name: 'In progress maintenance requests' });
    expect(calls.some((c) => c.url === '/api/v1/maintenance-requests?status=IN_PROGRESS&page=0&size=20')).toBe(true);
    expect(within(group).getByRole('button', { name: 'In progress' })).toHaveAttribute('aria-pressed', 'true');
    expect(within(group).getByRole('button', { name: 'All' })).toHaveAttribute('aria-pressed', 'false');
  });

  it('shows "Raise request" only with MAINTENANCE_REQUEST_RAISE', async () => {
    stubList();
    const user = userEvent.setup();
    const { unmount } = renderWithProviders(<MaintenancePage />, { permissions: ['MAINTENANCE_REQUEST_RAISE'], society });
    await screen.findByRole('list', { name: 'Maintenance requests' });
    await user.click(screen.getByRole('button', { name: 'Raise request' }));
    expect(await screen.findByRole('dialog', { name: 'Raise a maintenance request' })).toBeInTheDocument();
    unmount();

    renderWithProviders(<MaintenancePage />, {
      permissions: ['MAINTENANCE_REQUEST_ASSIGN', 'MAINTENANCE_REQUEST_UPDATE_STATUS'],
      roles: ['MAINTENANCE_STAFF'],
      society,
    });
    await screen.findByRole('list', { name: 'Maintenance requests' });
    expect(screen.queryByRole('button', { name: 'Raise request' })).not.toBeInTheDocument();
    expect(screen.getByText(/assigned to you/)).toBeInTheDocument();
  });

  it('denies access without any maintenance permission and makes no request', async () => {
    const calls = stubList();
    renderWithProviders(<MaintenancePage />, { permissions: ['ANNOUNCEMENT_VIEW'], society });

    expect(screen.getByText('No access to maintenance')).toBeInTheDocument();
    await waitFor(() => expect(calls).toHaveLength(0));
  });
});
