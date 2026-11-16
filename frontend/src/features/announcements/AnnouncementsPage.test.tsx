import { screen, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { afterEach, describe, expect, it, vi } from 'vitest';
import { renderWithProviders, stubFetch } from '@/features/property/test-utils';
import { AnnouncementsPage } from './AnnouncementsPage';

const longBody = 'Please note the schedule. '.repeat(20).trim();

const page = {
  content: [
    {
      id: 'a2',
      title: 'Lift service',
      body: longBody,
      targetType: 'BUILDING',
      targetId: 'b1',
      publishedByUserId: 'u1',
      publishedAt: '2024-05-02T04:30:00Z',
    },
    {
      id: 'a1',
      title: 'Water cut',
      body: 'From 10 to 12.',
      targetType: 'SOCIETY',
      targetId: null,
      publishedByUserId: 'u1',
      publishedAt: '2024-05-01T04:30:00Z',
    },
    {
      id: 'a0',
      title: 'Parcel waiting',
      body: '',
      targetType: 'FLAT',
      targetId: 'f1',
      publishedByUserId: 'u1',
      publishedAt: '2024-04-30T04:30:00Z',
    },
  ],
  page: 0,
  size: 20,
  totalElements: 3,
  totalPages: 1,
};
const building = { id: 'b1', name: 'Tower A', wing: null, flatCount: 2, createdAt: '2024-01-01T00:00:00Z' };

function stub() {
  return stubFetch((req) => {
    if (req.url.startsWith('/api/v1/announcements')) return { status: 200, body: page };
    if (req.url === '/api/v1/buildings/b1') return { status: 200, body: building };
    return { status: 404 };
  });
}

afterEach(() => {
  vi.unstubAllGlobals();
});

describe('AnnouncementsPage', () => {
  it('requests the first page without a society id (scope comes from the session, Req 6.7)', async () => {
    const calls = stub();
    renderWithProviders(<AnnouncementsPage />, { permissions: ['ANNOUNCEMENT_VIEW'] });

    await screen.findByRole('list', { name: 'Announcements' });
    expect(calls[0]?.url).toBe('/api/v1/announcements?page=0&size=20');
  });

  it('lists announcements in server order with IST time and audience text', async () => {
    stub();
    renderWithProviders(<AnnouncementsPage />, { permissions: ['ANNOUNCEMENT_VIEW'] });

    const list = await screen.findByRole('list', { name: 'Announcements' });
    const items = within(list).getAllByRole('article');
    expect(items.map((i) => within(i).getByRole('heading').textContent)).toEqual([
      'Lift service',
      'Water cut',
      'Parcel waiting',
    ]);
    expect(within(items[0]!).getByRole('link', { name: 'Lift service' })).toHaveAttribute('href', '/announcements/a2');
    expect(await within(items[0]!).findByText(/Building Tower A/)).toBeInTheDocument();
    expect(within(items[1]!).getByText(/Whole society/)).toBeInTheDocument();
    expect(within(items[2]!).getByText(/One flat/)).toBeInTheDocument();
    // 04:30 UTC is 10:00 am IST.
    expect(within(items[1]!).getByText(/1 May 2024/)).toHaveTextContent(/10:00/);
  });

  it('collapses a long body and expands it on request', async () => {
    stub();
    const user = userEvent.setup();
    renderWithProviders(<AnnouncementsPage />, { permissions: ['ANNOUNCEMENT_VIEW'] });

    const toggle = await screen.findByRole('button', { name: 'Show more of "Lift service"' });
    expect(toggle).toHaveAttribute('aria-expanded', 'false');
    expect(screen.queryByText(longBody)).not.toBeInTheDocument();

    await user.click(toggle);
    expect(toggle).toHaveAttribute('aria-expanded', 'true');
    expect(screen.getByText(longBody)).toBeInTheDocument();
  });

  it('hides the publish action without ANNOUNCEMENT_PUBLISH', async () => {
    stub();
    renderWithProviders(<AnnouncementsPage />, { permissions: ['ANNOUNCEMENT_VIEW'] });

    await screen.findByRole('list', { name: 'Announcements' });
    expect(screen.queryByRole('button', { name: 'Publish announcement' })).not.toBeInTheDocument();
  });

  it('opens the publish dialog for publishers', async () => {
    stub();
    const user = userEvent.setup();
    renderWithProviders(<AnnouncementsPage />, { permissions: ['ANNOUNCEMENT_VIEW', 'ANNOUNCEMENT_PUBLISH'] });

    await user.click(await screen.findByRole('button', { name: 'Publish announcement' }));
    expect(await screen.findByRole('dialog', { name: 'Publish an announcement' })).toBeInTheDocument();
  });

  it('shows no list and makes no request without ANNOUNCEMENT_VIEW', () => {
    const calls = stub();
    renderWithProviders(<AnnouncementsPage />, { permissions: [] });

    expect(screen.getByText('No access to announcements')).toBeInTheDocument();
    expect(calls).toHaveLength(0);
  });
});
