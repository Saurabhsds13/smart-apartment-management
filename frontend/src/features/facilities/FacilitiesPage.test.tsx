import { screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { afterEach, describe, expect, it, vi } from 'vitest';
import { renderWithProviders, stubFetch, type RecordedRequest } from '@/features/property/test-utils';
import { FacilitiesPage } from './FacilitiesPage';
import { aFacility, aWindow, pageOf, society } from './test-fixtures';

const facilities = [
  aFacility(),
  aFacility({ id: 'fac-2', name: 'Gym', approvalPolicy: 'STAFF_APPROVAL', capacity: 10, active: false, bookableWindow: aWindow({ closeTime: '24:00' }) }),
];

function stubList(onPost?: (req: RecordedRequest) => { status: number; body?: unknown }) {
  return stubFetch((req) => {
    if (req.url.startsWith('/api/v1/facilities') && req.method === 'GET') {
      return { status: 200, body: pageOf(facilities) };
    }
    if (req.url.startsWith('/api/v1/facilities/') && req.method === 'PUT') {
      return onPost ? onPost(req) : { status: 200, body: { ...facilities[1], active: true } };
    }
    if (req.url.startsWith('/api/v1/buildings')) return { status: 200, body: pageOf([]) };
    return { status: 404 };
  });
}

afterEach(() => {
  vi.unstubAllGlobals();
});

describe('FacilitiesPage', () => {
  it('lists facilities with approval policy, capacity, daily hours IST, and status as text (Req 12.1, 19.1)', async () => {
    stubList();
    renderWithProviders(<FacilitiesPage />, { permissions: ['FACILITY_CONFIGURE'], society });

    const rows = await screen.findAllByRole('row');
    // header + 2 facilities
    expect(rows).toHaveLength(3);
    expect(rows[1]).toHaveTextContent('Clubhouse');
    expect(rows[1]).toHaveTextContent('Auto-confirm');
    expect(rows[1]).toHaveTextContent('06:00\u201322:00 IST');
    expect(rows[1]).toHaveTextContent('Active');
    expect(rows[2]).toHaveTextContent('Needs staff approval');
    expect(rows[2]).toHaveTextContent('06:00\u201324:00 IST');
    expect(rows[2]).toHaveTextContent('Inactive');
  });

  it('shows "Add facility" and edit/deactivate only to configurers', async () => {
    stubList();
    renderWithProviders(<FacilitiesPage />, { permissions: ['FACILITY_CONFIGURE'], society });
    await screen.findByText('Clubhouse');
    expect(screen.getByRole('button', { name: 'Add facility' })).toBeInTheDocument();
    expect(screen.getAllByRole('button', { name: 'Edit' })).toHaveLength(2);
    expect(screen.getByRole('button', { name: 'Deactivate' })).toBeInTheDocument();
  });

  it('hides configure controls and shows "Book" on active facilities for a booker', async () => {
    stubList();
    renderWithProviders(<FacilitiesPage />, { permissions: ['BOOKING_MANAGE'], society });
    await screen.findByText('Clubhouse');
    expect(screen.queryByRole('button', { name: 'Add facility' })).not.toBeInTheDocument();
    expect(screen.queryByRole('button', { name: 'Edit' })).not.toBeInTheDocument();
    // Only the active facility (Clubhouse) is bookable.
    expect(screen.getAllByRole('button', { name: 'Book' })).toHaveLength(1);
  });

  it('denies access without any facility permission and makes no request', async () => {
    const calls = stubList();
    renderWithProviders(<FacilitiesPage />, { permissions: ['ANNOUNCEMENT_VIEW'], society });
    expect(screen.getByText('No access to facilities')).toBeInTheDocument();
    await waitFor(() => expect(calls).toHaveLength(0));
  });

  it('deactivates an active facility via PUT with active:false', async () => {
    const calls = stubList((req) => ({ status: 200, body: { ...(req.body as object), id: 'fac-1', name: 'Clubhouse' } }));
    const user = userEvent.setup();
    renderWithProviders(<FacilitiesPage />, { permissions: ['FACILITY_CONFIGURE'], society });
    await screen.findByText('Clubhouse');

    await user.click(screen.getByRole('button', { name: 'Deactivate' }));
    await waitFor(() => expect(calls.some((c) => c.method === 'PUT')).toBe(true));
    const put = calls.find((c) => c.method === 'PUT')!;
    expect(put.url).toBe('/api/v1/facilities/fac-1');
    expect(put.body).toMatchObject({ active: false, name: 'Clubhouse' });
  });

  it('creates a facility, mapping a bookableWindow.* server error to the field', async () => {
    const calls = stubFetch((req) => {
      if (req.url.startsWith('/api/v1/facilities') && req.method === 'GET') return { status: 200, body: pageOf(facilities) };
      if (req.url === '/api/v1/facilities' && req.method === 'POST') {
        return {
          status: 400,
          body: { title: 'Invalid', status: 400, errors: [{ field: 'bookableWindow.slotMinutes', message: 'The slot must divide a day.' }] },
        };
      }
      return { status: 404 };
    });
    const user = userEvent.setup();
    renderWithProviders(<FacilitiesPage />, { permissions: ['FACILITY_CONFIGURE'], society });
    await screen.findByText('Clubhouse');

    await user.click(screen.getByRole('button', { name: 'Add facility' }));
    const dialog = await screen.findByRole('dialog', { name: 'Add facility' });
    await user.type(within(dialog).getByLabelText(/Name/i), 'Tennis court');
    await user.click(within(dialog).getByRole('button', { name: 'Add facility' }));

    expect(await within(dialog).findByText('The slot must divide a day.')).toBeInTheDocument();
    expect(calls.some((c) => c.method === 'POST' && c.url === '/api/v1/facilities')).toBe(true);
  });
});
