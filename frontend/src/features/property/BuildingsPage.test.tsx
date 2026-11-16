import { screen, within } from '@testing-library/react';
import { afterEach, describe, expect, it, vi } from 'vitest';
import { BuildingsPage } from './BuildingsPage';
import { renderWithProviders, stubFetch } from './test-utils';

const page = {
  content: [{ id: 'b1', name: 'Tower A', wing: 'North', flatCount: 3, createdAt: '2024-01-01T00:00:00Z' }],
  page: 0,
  size: 20,
  totalElements: 1,
  totalPages: 1,
};

afterEach(() => {
  vi.unstubAllGlobals();
});

/** Hiding actions is a UX affordance only; the server authorizes every call (Req 17.1). */
describe('BuildingsPage role-aware actions', () => {
  it('shows add, edit, and delete actions to actors with PROPERTY_STRUCTURE_MANAGE', async () => {
    stubFetch(() => ({ status: 200, body: page }));
    renderWithProviders(<BuildingsPage />, { permissions: ['PROPERTY_STRUCTURE_MANAGE'] });

    const table = await screen.findByRole('table', { name: 'Buildings in your society' });
    expect(within(table).getByRole('link', { name: 'Tower A' })).toHaveAttribute('href', '/buildings/b1');
    expect(screen.getByRole('button', { name: 'Add building' })).toBeInTheDocument();
    expect(within(table).getByRole('button', { name: 'Edit Tower A' })).toBeInTheDocument();
    expect(within(table).getByRole('button', { name: 'Delete Tower A' })).toBeInTheDocument();
  });

  it('hides management actions from actors without the permission', async () => {
    stubFetch(() => ({ status: 200, body: page }));
    renderWithProviders(<BuildingsPage />, { permissions: [] });

    const table = await screen.findByRole('table', { name: 'Buildings in your society' });
    expect(within(table).getByRole('link', { name: 'Tower A' })).toBeInTheDocument();
    expect(screen.queryByRole('button', { name: 'Add building' })).not.toBeInTheDocument();
    expect(within(table).queryByRole('button', { name: /Edit|Delete/ })).not.toBeInTheDocument();
  });

  it('requests the first page without a society id (tenant scope comes from the session)', async () => {
    const calls = stubFetch(() => ({ status: 200, body: page }));
    renderWithProviders(<BuildingsPage />, { permissions: ['PROPERTY_STRUCTURE_MANAGE'] });

    await screen.findByRole('table');
    expect(calls[0]?.url).toBe('/api/v1/buildings?page=0&size=20');
  });
});
