import { screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { renderWithProviders, stubFetch, type RecordedRequest } from '@/features/property/test-utils';
import { BookingsPage } from './BookingsPage';
import { aBooking, pageOf, society } from './test-fixtures';

/** A fixed "now" so canCancel/canMarkNoShow are deterministic. */
const NOW = new Date('2024-05-05T00:00:00Z');

function stubBookings(onAction?: (req: RecordedRequest) => { status: number; body?: unknown }, content = [aBooking()]) {
  return stubFetch((req) => {
    if (req.url.startsWith('/api/v1/bookings') && req.method === 'GET') {
      const status = new URL(req.url, 'http://x').searchParams.get('status');
      const filtered = status ? content.filter((b) => b.status === status) : content;
      return { status: 200, body: pageOf(filtered) };
    }
    if (req.method === 'POST' && req.url.startsWith('/api/v1/bookings/')) {
      return onAction ? onAction(req) : { status: 200, body: aBooking({ status: 'CONFIRMED' }) };
    }
    return { status: 404 };
  });
}

beforeEach(() => {
  vi.useFakeTimers({ now: NOW, toFake: ['Date'] });
});

afterEach(() => {
  vi.useRealTimers();
  vi.unstubAllGlobals();
});

describe('BookingsPage', () => {
  it('lists bookings with facility, flat, IST window, attendees, and status as text (Req 12.2, 19.1)', async () => {
    stubBookings();
    renderWithProviders(<BookingsPage />, { permissions: ['BOOKING_VIEW'], society, path: '/bookings', route: '/bookings' });

    const rows = await screen.findAllByRole('row');
    expect(rows[1]).toHaveTextContent('Clubhouse');
    expect(rows[1]).toHaveTextContent('Tower A \u00B7 Flat A-101');
    expect(rows[1]).toHaveTextContent('Confirmed');
    // 04:30 UTC is 10:00 IST.
    expect(rows[1]).toHaveTextContent(/10:00/);
  });

  it('requests the chosen status and marks the filter pressed', async () => {
    const calls = stubBookings(undefined, [aBooking({ status: 'PENDING' })]);
    const user = userEvent.setup({ advanceTimers: vi.advanceTimersByTime });
    renderWithProviders(<BookingsPage />, { permissions: ['BOOKING_VIEW'], society, path: '/bookings', route: '/bookings' });
    await screen.findAllByRole('row');

    const group = screen.getByRole('group', { name: 'Filter by status' });
    await user.click(within(group).getByRole('button', { name: 'Pending' }));

    await waitFor(() =>
      expect(calls.some((c) => c.method === 'GET' && c.url.includes('status=PENDING'))).toBe(true),
    );
    expect(within(group).getByRole('button', { name: 'Pending' })).toHaveAttribute('aria-pressed', 'true');
    expect(within(group).getByRole('button', { name: 'All' })).toHaveAttribute('aria-pressed', 'false');
  });

  it('shows Approve/Reject on a pending booking only with BOOKING_APPROVE', async () => {
    stubBookings(undefined, [aBooking({ status: 'PENDING', startAt: '2024-06-01T04:30:00Z', endAt: '2024-06-01T05:30:00Z' })]);
    const { unmount } = renderWithProviders(<BookingsPage />, {
      permissions: ['BOOKING_APPROVE', 'BOOKING_MANAGE', 'BOOKING_VIEW'],
      roles: ['FACILITY_MANAGER'],
      society,
      path: '/bookings',
      route: '/bookings',
    });
    await screen.findAllByRole('row');
    expect(screen.getByRole('button', { name: 'Approve' })).toBeInTheDocument();
    expect(screen.getByRole('button', { name: 'Reject' })).toBeInTheDocument();
    unmount();

    renderWithProviders(<BookingsPage />, { permissions: ['BOOKING_VIEW'], society, path: '/bookings', route: '/bookings' });
    await screen.findAllByRole('row');
    expect(screen.queryByRole('button', { name: 'Approve' })).not.toBeInTheDocument();
  });

  it('offers Cancel for a future holding booking (BOOKING_MANAGE) and no-show for a passed confirmed one (BOOKING_APPROVE)', async () => {
    const future = aBooking({ id: 'future', status: 'CONFIRMED', startAt: '2024-06-01T04:30:00Z', endAt: '2024-06-01T05:30:00Z' });
    const past = aBooking({ id: 'past', status: 'CONFIRMED', startAt: '2024-05-01T04:30:00Z', endAt: '2024-05-01T05:30:00Z' });
    stubBookings(undefined, [future, past]);
    renderWithProviders(<BookingsPage />, {
      permissions: ['BOOKING_MANAGE', 'BOOKING_APPROVE', 'BOOKING_VIEW'],
      roles: ['FACILITY_MANAGER'],
      society,
      path: '/bookings',
      route: '/bookings',
    });
    const rows = await screen.findAllByRole('row');
    // future booking row has Cancel but not Mark no-show
    expect(within(rows[1]!).getByRole('button', { name: 'Cancel' })).toBeInTheDocument();
    expect(within(rows[1]!).queryByRole('button', { name: 'Mark no-show' })).not.toBeInTheDocument();
    // past booking row has Mark no-show but not Cancel
    expect(within(rows[2]!).getByRole('button', { name: 'Mark no-show' })).toBeInTheDocument();
    expect(within(rows[2]!).queryByRole('button', { name: 'Cancel' })).not.toBeInTheDocument();
  });

  it('approves a pending booking via POST /approve', async () => {
    const calls = stubBookings(() => ({ status: 200, body: aBooking({ status: 'CONFIRMED' }) }), [
      aBooking({ status: 'PENDING', startAt: '2024-06-01T04:30:00Z', endAt: '2024-06-01T05:30:00Z' }),
    ]);
    const user = userEvent.setup({ advanceTimers: vi.advanceTimersByTime });
    renderWithProviders(<BookingsPage />, {
      permissions: ['BOOKING_APPROVE', 'BOOKING_VIEW'],
      roles: ['FACILITY_MANAGER'],
      society,
      path: '/bookings',
      route: '/bookings',
    });
    await screen.findAllByRole('row');
    await user.click(screen.getByRole('button', { name: 'Approve' }));

    await waitFor(() => expect(calls.some((c) => c.method === 'POST' && c.url.endsWith('/approve'))).toBe(true));
    expect(await screen.findByText('Booking approved.')).toBeInTheDocument();
  });

  it('shows a 409 as a toast when an action loses the race', async () => {
    const calls = stubBookings(() => ({ status: 409, body: { status: 409, detail: 'Already decided.' } }), [
      aBooking({ status: 'PENDING', startAt: '2024-06-01T04:30:00Z', endAt: '2024-06-01T05:30:00Z' }),
    ]);
    const user = userEvent.setup({ advanceTimers: vi.advanceTimersByTime });
    renderWithProviders(<BookingsPage />, {
      permissions: ['BOOKING_APPROVE', 'BOOKING_VIEW'],
      roles: ['FACILITY_MANAGER'],
      society,
      path: '/bookings',
      route: '/bookings',
    });
    await screen.findAllByRole('row');
    await user.click(screen.getByRole('button', { name: 'Approve' }));
    expect(await screen.findByText('Already decided.')).toBeInTheDocument();
    // a refetch is triggered after the conflict
    await waitFor(() => expect(calls.filter((c) => c.method === 'GET').length).toBeGreaterThan(1));
  });
});
