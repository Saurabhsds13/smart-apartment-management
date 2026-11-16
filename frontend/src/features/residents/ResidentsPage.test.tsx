import { screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { afterEach, describe, expect, it, vi } from 'vitest';
import { renderWithProviders, stubFetch } from '@/features/property/test-utils';
import { ResidentsPage } from './ResidentsPage';

const page = {
  content: [
    {
      id: 'a1',
      flatId: 'f1',
      flatIdentifier: 'A-101',
      buildingName: 'Tower A',
      userId: 'u2',
      fullName: 'Asha Rao',
      email: 'asha@example.com',
      relation: 'OWNER',
      parentAssociationId: null,
      startAt: '2024-01-01T00:00:00Z',
      endAt: null,
      active: true,
    },
  ],
  page: 0,
  size: 20,
  totalElements: 1,
  totalPages: 1,
};

afterEach(() => {
  vi.unstubAllGlobals();
});

describe('ResidentsPage', () => {
  it('lists residents with relation and status as text and links to the flat', async () => {
    const calls = stubFetch(() => ({ status: 200, body: page }));
    renderWithProviders(<ResidentsPage />, { permissions: ['RESIDENT_MANAGE'] });

    const table = await screen.findByRole('table', { name: 'Residents in your society' });
    expect(calls[0]?.url).toBe('/api/v1/residents?page=0&size=20');
    expect(within(table).getByText('Asha Rao')).toBeInTheDocument();
    expect(within(table).getByText('Owner')).toBeInTheDocument();
    expect(within(table).getByText('Active')).toBeInTheDocument();
    expect(within(table).getByRole('link', { name: 'Tower A · A-101' })).toHaveAttribute('href', '/flats/f1/residents');
  });

  it('sends the debounced search term and resets to the first page', async () => {
    const calls = stubFetch(() => ({ status: 200, body: page }));
    const user = userEvent.setup();
    renderWithProviders(<ResidentsPage />, { permissions: ['RESIDENT_MANAGE'] });

    await screen.findByRole('table');
    await user.type(screen.getByLabelText('Search residents'), 'asha');

    await waitFor(() => expect(calls.map((c) => c.url)).toContain('/api/v1/residents?q=asha&page=0&size=20'));
    // Debounced: no request per keystroke.
    expect(calls.some((c) => c.url.includes('q=a&') || c.url.includes('q=as&'))).toBe(false);
  });

  it('does not query the directory without RESIDENT_MANAGE', () => {
    const calls = stubFetch(() => ({ status: 200, body: page }));
    renderWithProviders(<ResidentsPage />, { permissions: [] });

    expect(screen.getByText('No access to the resident directory')).toBeInTheDocument();
    expect(calls).toHaveLength(0);
  });
});
