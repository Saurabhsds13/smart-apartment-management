import { screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { afterEach, describe, expect, it, vi } from 'vitest';
import { renderWithProviders, stubFetch, type RecordedRequest } from '@/features/property/test-utils';
import { RequestBookingDialog } from './RequestBookingDialog';
import { aBooking, aFacility, pageOf, society } from './test-fixtures';

const building = { id: 'b1', name: 'Tower A', wing: null, flatCount: 1, createdAt: '2024-01-01T00:00:00Z' };
const flat = { id: 'f1', buildingId: 'b1', buildingName: 'Tower A', identifier: 'A-101', floor: 1, areaSqFt: null };

function stub(onCreate: (req: RecordedRequest) => { status: number; body?: unknown }) {
  return stubFetch((req) => {
    if (req.url.startsWith('/api/v1/buildings/b1/flats')) return { status: 200, body: pageOf([flat]) };
    if (req.url.startsWith('/api/v1/buildings')) return { status: 200, body: pageOf([building]) };
    if (req.url.includes('/availability')) {
      return { status: 200, body: [{ startAt: '2025-01-15T04:30:00Z', endAt: '2025-01-15T05:30:00Z', pending: false }] };
    }
    if (req.url === '/api/v1/bookings' && req.method === 'POST') return onCreate(req);
    return { status: 404 };
  });
}

async function fillForm(user: ReturnType<typeof userEvent.setup>, dialog: HTMLElement) {
  await within(dialog).findByRole('option', { name: 'Tower A' });
  await user.selectOptions(within(dialog).getByRole('combobox', { name: /^Building/ }), 'b1');
  await within(dialog).findByRole('option', { name: /A-101/ });
  await user.selectOptions(within(dialog).getByRole('combobox', { name: /^Flat/ }), 'f1');
  const date = within(dialog).getByLabelText(/^Date/);
  await user.clear(date);
  await user.type(date, '2025-01-15');
  const start = within(dialog).getByLabelText(/^Start time/);
  await user.clear(start);
  await user.type(start, '10:00');
  await user.selectOptions(within(dialog).getByRole('combobox', { name: /^Duration/ }), '60');
  const attendees = within(dialog).getByLabelText(/^Attendees/);
  await user.clear(attendees);
  await user.type(attendees, '4');
}

afterEach(() => {
  vi.unstubAllGlobals();
});

describe('RequestBookingDialog', () => {
  it('sends an ISO offset body in IST (+05:30) and reports a confirmed booking', async () => {
    const calls = stub(() => ({ status: 201, body: aBooking({ status: 'CONFIRMED' }) }));
    const user = userEvent.setup();
    renderWithProviders(<RequestBookingDialog open onOpenChange={() => {}} facility={aFacility()} />, {
      permissions: ['BOOKING_MANAGE'],
      society,
    });
    const dialog = await screen.findByRole('dialog', { name: 'Book Clubhouse' });
    await fillForm(user, dialog);
    await user.click(within(dialog).getByRole('button', { name: 'Request booking' }));

    await waitFor(() => expect(calls.some((c) => c.method === 'POST')).toBe(true));
    const post = calls.find((c) => c.method === 'POST')!;
    expect(post.body).toEqual({
      facilityId: 'fac-1',
      flatId: 'f1',
      startAt: '2025-01-15T10:00:00+05:30',
      endAt: '2025-01-15T11:00:00+05:30',
      attendees: 4,
    });
    expect(await screen.findByText('Booking confirmed.')).toBeInTheDocument();
  });

  it('tells the user a staff-approval booking is pending', async () => {
    stub(() => ({ status: 201, body: aBooking({ status: 'PENDING' }) }));
    const user = userEvent.setup();
    renderWithProviders(
      <RequestBookingDialog open onOpenChange={() => {}} facility={aFacility({ approvalPolicy: 'STAFF_APPROVAL' })} />,
      { permissions: ['BOOKING_MANAGE'], society },
    );
    const dialog = await screen.findByRole('dialog', { name: 'Book Clubhouse' });
    await fillForm(user, dialog);
    await user.click(within(dialog).getByRole('button', { name: 'Request booking' }));
    expect(await screen.findByText(/pending staff approval/i)).toBeInTheDocument();
  });

  it('maps a server startAt field error onto the start time control', async () => {
    stub(() => ({
      status: 400,
      body: { status: 400, errors: [{ field: 'startAt', message: 'The start time must not be in the past.' }] },
    }));
    const user = userEvent.setup();
    renderWithProviders(<RequestBookingDialog open onOpenChange={() => {}} facility={aFacility()} />, {
      permissions: ['BOOKING_MANAGE'],
      society,
    });
    const dialog = await screen.findByRole('dialog', { name: 'Book Clubhouse' });
    await fillForm(user, dialog);
    await user.click(within(dialog).getByRole('button', { name: 'Request booking' }));
    expect(await within(dialog).findByText('The start time must not be in the past.')).toBeInTheDocument();
  });

  it('shows a 409 overlap alert instead of a field error', async () => {
    stub(() => ({ status: 409, body: { status: 409, detail: 'That window is taken.' } }));
    const user = userEvent.setup();
    renderWithProviders(<RequestBookingDialog open onOpenChange={() => {}} facility={aFacility()} />, {
      permissions: ['BOOKING_MANAGE'],
      society,
    });
    const dialog = await screen.findByRole('dialog', { name: 'Book Clubhouse' });
    await fillForm(user, dialog);
    await user.click(within(dialog).getByRole('button', { name: 'Request booking' }));
    expect(await within(dialog).findByText(/overlaps an existing booking/i)).toBeInTheDocument();
  });

  it('renders the taken intervals for the chosen date in an accessible list', async () => {
    stub(() => ({ status: 201, body: aBooking() }));
    const user = userEvent.setup();
    renderWithProviders(<RequestBookingDialog open onOpenChange={() => {}} facility={aFacility()} />, {
      permissions: ['BOOKING_MANAGE'],
      society,
    });
    const dialog = await screen.findByRole('dialog', { name: 'Book Clubhouse' });
    const date = within(dialog).getByLabelText(/^Date/);
    await user.clear(date);
    await user.type(date, '2025-01-15');
    const list = await within(dialog).findByRole('list', { name: 'Taken times on the chosen date' });
    // 04:30 UTC is 10:00 IST, 05:30 UTC is 11:00 IST.
    const item = within(list).getByRole('listitem');
    expect(item).toHaveTextContent(/10:00/);
    expect(item).toHaveTextContent(/11:00/);
  });
});
