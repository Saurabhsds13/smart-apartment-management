import { screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { afterEach, describe, expect, it, vi } from 'vitest';
import { renderWithProviders, stubFetch } from '@/features/property/test-utils';
import { FlatResidentsPage } from './FlatResidentsPage';
import type { Resident } from './api';

const base: Omit<Resident, 'id' | 'userId' | 'fullName' | 'relation' | 'parentAssociationId'> = {
  flatId: 'f1',
  flatIdentifier: 'A-101',
  buildingName: 'Tower A',
  email: null,
  startAt: '2024-01-01T00:00:00Z',
  endAt: null,
  active: true,
};

// The signed-in test user is 'u1' (see renderWithProviders): here they are the owner.
const owner: Resident = { ...base, id: 'a-owner', userId: 'u1', fullName: 'Asha Rao', relation: 'OWNER', parentAssociationId: null };
const tenant: Resident = { ...base, id: 'a-tenant', userId: 'u2', fullName: 'Ravi K', relation: 'TENANT', parentAssociationId: null };
const ownFamily: Resident = { ...base, id: 'a-fam1', userId: 'u3', fullName: 'Meera Rao', relation: 'FAMILY', parentAssociationId: 'a-owner' };
const tenantFamily: Resident = { ...base, id: 'a-fam2', userId: 'u4', fullName: 'Dev K', relation: 'FAMILY', parentAssociationId: 'a-tenant' };
const ended: Resident = {
  ...base,
  id: 'a-old',
  userId: 'u5',
  fullName: 'Old Tenant',
  relation: 'TENANT',
  parentAssociationId: null,
  endAt: '2023-12-31T00:00:00Z',
  active: false,
};
const active = [owner, tenant, ownFamily, tenantFamily];

function render(permissions: string[]) {
  return renderWithProviders(<FlatResidentsPage />, {
    permissions,
    path: '/flats/:flatId/residents',
    route: '/flats/f1/residents',
  });
}

afterEach(() => {
  vi.unstubAllGlobals();
});

/** Hiding actions is a UX affordance only; the server authorizes every call (Req 17.1). */
describe('FlatResidentsPage role-aware actions', () => {
  it('lets a resident manager add any relation and end every active occupancy', async () => {
    stubFetch(() => ({ status: 200, body: active }));
    render(['RESIDENT_MANAGE']);

    const table = await screen.findByRole('table', { name: 'Residents of Flat A-101' });
    expect(within(table).getAllByRole('button', { name: /End occupancy for/ })).toHaveLength(4);
    expect(within(table).getAllByText('Active')).toHaveLength(4);

    await userEvent.setup().click(screen.getByRole('button', { name: 'Add resident' }));
    const relation = await screen.findByLabelText(/Relation/);
    expect(within(relation).getAllByRole('option').map((o) => o.textContent)).toEqual(['Owner', 'Tenant', 'Family member']);
  });

  it('lets an owner with FAMILY_MEMBER_MANAGE add family and end only their own family members', async () => {
    stubFetch(() => ({ status: 200, body: active }));
    render(['FAMILY_MEMBER_MANAGE']);

    const table = await screen.findByRole('table', { name: 'Residents of Flat A-101' });
    const endButtons = within(table).getAllByRole('button', { name: /End occupancy for/ });
    expect(endButtons.map((b) => b.getAttribute('aria-label'))).toEqual(['End occupancy for Meera Rao']);
    expect(screen.queryByRole('button', { name: 'Add resident' })).not.toBeInTheDocument();

    await userEvent.setup().click(screen.getByRole('button', { name: 'Add family member' }));
    const relation = await screen.findByLabelText(/Relation/);
    expect(within(relation).getAllByRole('option').map((o) => o.textContent)).toEqual(['Family member']);
    const household = screen.getByLabelText(/Belongs to household/);
    expect(within(household).getAllByRole('option').map((o) => o.textContent)).toEqual([
      'Choose an owner or tenant',
      'Asha Rao (Owner)',
    ]);
  });

  it('shows no management actions to a member without resident permissions', async () => {
    stubFetch(() => ({ status: 200, body: active }));
    render([]);

    const table = await screen.findByRole('table', { name: 'Residents of Flat A-101' });
    expect(within(table).queryByRole('button')).not.toBeInTheDocument();
    expect(screen.queryByRole('button', { name: /Add/ })).not.toBeInTheDocument();
  });

  it('loads ended occupancies when the toggle is switched on and shows their status as text', async () => {
    const calls = stubFetch((req) => ({
      status: 200,
      body: req.url.includes('includeEnded=true') ? [...active, ended] : active,
    }));
    render(['RESIDENT_MANAGE']);

    await screen.findByRole('table', { name: 'Residents of Flat A-101' });
    expect(calls[0]?.url).toBe('/api/v1/flats/f1/residents?includeEnded=false');

    await userEvent.setup().click(screen.getByLabelText('Show ended occupancies'));
    const table = await screen.findByRole('table', { name: 'Residents of Flat A-101, including ended occupancies' });
    const row = within(table).getByText('Old Tenant').closest('tr') as HTMLElement;
    expect(within(row).getByText('Ended')).toBeInTheDocument();
    expect(within(row).queryByRole('button')).not.toBeInTheDocument();
  });

  it('ends an occupancy after confirmation', async () => {
    const calls = stubFetch((req) =>
      req.method === 'POST' ? { status: 200, body: { ...tenant, active: false, endAt: '2024-06-01T00:00:00Z' } } : { status: 200, body: active },
    );
    const user = userEvent.setup();
    render(['RESIDENT_MANAGE']);

    await user.click(await screen.findByRole('button', { name: 'End occupancy for Ravi K' }));
    const dialog = await screen.findByRole('dialog', { name: 'End occupancy for Ravi K?' });
    await user.click(within(dialog).getByRole('button', { name: 'End occupancy' }));

    await waitFor(() =>
      expect(calls.some((c) => c.method === 'POST' && c.url === '/api/v1/flats/f1/residents/a-tenant/end')).toBe(true),
    );
  });
});
