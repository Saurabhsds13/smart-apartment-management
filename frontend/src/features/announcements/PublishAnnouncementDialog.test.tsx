import { screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { afterEach, describe, expect, it, vi } from 'vitest';
import { renderWithProviders, stubFetch, type RecordedRequest } from '@/features/property/test-utils';
import { PublishAnnouncementDialog } from './PublishAnnouncementDialog';

const buildings = {
  content: [{ id: 'b1', name: 'Tower A', wing: 'North', flatCount: 2, createdAt: '2024-01-01T00:00:00Z' }],
  page: 0,
  size: 20,
  totalElements: 1,
  totalPages: 1,
};
const flats = {
  content: [{ id: 'f1', buildingId: 'b1', buildingName: 'Tower A', identifier: 'A-101', floor: 1, areaSqFt: null }],
  page: 0,
  size: 20,
  totalElements: 1,
  totalPages: 1,
};
const created = {
  id: 'a1',
  title: 'Water cut',
  body: '',
  targetType: 'SOCIETY',
  targetId: null,
  publishedByUserId: 'u1',
  publishedAt: '2024-05-01T04:30:00Z',
};

/** Serves property lookups; `onPost` answers the publish call. */
function stub(onPost: (req: RecordedRequest) => { status: number; body?: unknown } = () => ({ status: 201, body: created })) {
  return stubFetch((req) => {
    if (req.method === 'POST') return onPost(req);
    if (req.url.startsWith('/api/v1/buildings/b1/flats')) return { status: 200, body: flats };
    if (req.url.startsWith('/api/v1/buildings')) return { status: 200, body: buildings };
    return { status: 404 };
  });
}

const posts = (calls: RecordedRequest[]): RecordedRequest[] => calls.filter((c) => c.method === 'POST');

afterEach(() => {
  vi.unstubAllGlobals();
});

describe('PublishAnnouncementDialog', () => {
  it('blocks a blank title with an associated error and sends nothing (Req 6.2, 19.4)', async () => {
    const calls = stub();
    const user = userEvent.setup();
    renderWithProviders(<PublishAnnouncementDialog open onOpenChange={() => undefined} />);

    const title = screen.getByLabelText(/^Title/);
    expect(title).toHaveFocus();
    expect(title).toHaveAccessibleDescription('0 of 200 characters');
    await user.click(screen.getByRole('button', { name: 'Publish' }));

    expect(await screen.findByText('Enter a title.')).toBeInTheDocument();
    expect(title).toHaveAttribute('aria-invalid', 'true');
    expect(title).toHaveAccessibleDescription('Enter a title. (0 of 200 characters)');
    expect(posts(calls)).toHaveLength(0);
  });

  it('updates the character counter as the user types', async () => {
    stub();
    const user = userEvent.setup();
    renderWithProviders(<PublishAnnouncementDialog open onOpenChange={() => undefined} />);

    await user.type(screen.getByLabelText(/^Title/), 'Hello');
    expect(screen.getByLabelText(/^Title/)).toHaveAccessibleDescription('5 of 200 characters');
    await user.type(screen.getByLabelText(/^Message/), 'Hi');
    expect(screen.getByLabelText(/^Message/)).toHaveAccessibleDescription('Optional. 2 of 5,000 characters');
  });

  it('posts a society-wide announcement with no target and closes on success', async () => {
    const calls = stub();
    const onOpenChange = vi.fn();
    const onPublished = vi.fn();
    const user = userEvent.setup();
    renderWithProviders(<PublishAnnouncementDialog open onOpenChange={onOpenChange} onPublished={onPublished} />);

    await user.type(screen.getByLabelText(/^Title/), '  Water cut  ');
    await user.type(screen.getByLabelText(/^Message/), 'From 10 to 12.');
    expect(screen.getByRole('radio', { name: /Whole society/ })).toBeChecked();
    await user.click(screen.getByRole('button', { name: 'Publish' }));

    await waitFor(() => expect(onOpenChange).toHaveBeenCalledWith(false));
    expect(onPublished).toHaveBeenCalled();
    expect(posts(calls)).toEqual([
      {
        method: 'POST',
        url: '/api/v1/announcements',
        body: { title: 'Water cut', body: 'From 10 to 12.', targetType: 'SOCIETY', targetId: null },
      },
    ]);
    expect(await screen.findByText('Announcement "Water cut" published.')).toBeInTheDocument();
  });

  it('requires and sends the chosen building for a building audience', async () => {
    const calls = stub();
    const onOpenChange = vi.fn();
    const user = userEvent.setup();
    renderWithProviders(<PublishAnnouncementDialog open onOpenChange={onOpenChange} />);

    await user.type(screen.getByLabelText(/^Title/), 'Lift service');
    await user.click(screen.getByRole('radio', { name: /One building/ }));
    await user.click(screen.getByRole('button', { name: 'Publish' }));
    expect(await screen.findByText('Choose a building.')).toBeInTheDocument();
    expect(posts(calls)).toHaveLength(0);

    await screen.findByRole('option', { name: 'Tower A (North)' });
    await user.selectOptions(screen.getByRole('combobox', { name: /^Building/ }), 'b1');
    await user.click(screen.getByRole('button', { name: 'Publish' }));

    await waitFor(() => expect(onOpenChange).toHaveBeenCalledWith(false));
    expect(posts(calls)[0]?.body).toEqual({ title: 'Lift service', body: '', targetType: 'BUILDING', targetId: 'b1' });
  });

  it("loads the selected building's flats and sends the chosen flat for a flat audience", async () => {
    const calls = stub();
    const onOpenChange = vi.fn();
    const user = userEvent.setup();
    renderWithProviders(<PublishAnnouncementDialog open onOpenChange={onOpenChange} />);

    await user.type(screen.getByLabelText(/^Title/), 'Parcel waiting');
    await user.click(screen.getByRole('radio', { name: /One flat/ }));
    expect(screen.getByRole('combobox', { name: /^Flat/ })).toBeDisabled();

    await screen.findByRole('option', { name: 'Tower A (North)' });
    await user.selectOptions(screen.getByRole('combobox', { name: /^Building/ }), 'b1');
    await screen.findByRole('option', { name: 'A-101 · Floor 1' });
    expect(calls.some((c) => c.url === '/api/v1/buildings/b1/flats?page=0&size=20')).toBe(true);

    await user.click(screen.getByRole('button', { name: 'Publish' }));
    expect(await screen.findByText('Choose a flat.')).toBeInTheDocument();
    expect(posts(calls)).toHaveLength(0);

    await user.selectOptions(screen.getByRole('combobox', { name: /^Flat/ }), 'f1');
    await user.click(screen.getByRole('button', { name: 'Publish' }));

    await waitFor(() => expect(onOpenChange).toHaveBeenCalledWith(false));
    expect(posts(calls)[0]?.body).toEqual({ title: 'Parcel waiting', body: '', targetType: 'FLAT', targetId: 'f1' });
  });

  it('shows server field errors on the matching fields, mapping targetId to the target select', async () => {
    stub(() => ({
      status: 400,
      body: {
        status: 400,
        title: 'Validation failed',
        errors: [
          { field: 'title', message: 'Title must be at most 200 characters.' },
          { field: 'targetId', message: 'That building is not in your society.' },
        ],
      },
    }));
    const onOpenChange = vi.fn();
    const user = userEvent.setup();
    renderWithProviders(<PublishAnnouncementDialog open onOpenChange={onOpenChange} />);

    await user.type(screen.getByLabelText(/^Title/), 'Lift service');
    await user.click(screen.getByRole('radio', { name: /One building/ }));
    await screen.findByRole('option', { name: 'Tower A (North)' });
    await user.selectOptions(screen.getByRole('combobox', { name: /^Building/ }), 'b1');
    await user.click(screen.getByRole('button', { name: 'Publish' }));

    expect(await screen.findByText('That building is not in your society.')).toBeInTheDocument();
    expect(screen.getByRole('combobox', { name: /^Building/ })).toHaveAttribute('aria-invalid', 'true');
    expect(screen.getByLabelText(/^Title/)).toHaveAttribute('aria-invalid', 'true');
    // Mapped field errors are not repeated in a general alert inside the dialog.
    expect(within(screen.getByRole('dialog')).queryByRole('alert')).not.toBeInTheDocument();
    expect(onOpenChange).not.toHaveBeenCalled();
  });

  it('shows a general alert when the failure is not about a field', async () => {
    stub(() => ({ status: 403, body: { status: 403, title: 'Forbidden' } }));
    const user = userEvent.setup();
    renderWithProviders(<PublishAnnouncementDialog open onOpenChange={() => undefined} />);

    await user.type(screen.getByLabelText(/^Title/), 'Water cut');
    await user.click(screen.getByRole('button', { name: 'Publish' }));

    expect(await screen.findByText('You do not have permission to do that.')).toBeInTheDocument();
  });
});
