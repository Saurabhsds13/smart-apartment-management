import { screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { afterEach, describe, expect, it, vi } from 'vitest';
import { renderWithProviders, stubFetch, type RecordedRequest } from '@/features/property/test-utils';
import { RaiseRequestDialog } from './RaiseRequestDialog';
import { aRequest, pageOf } from './test-fixtures';

const buildings = pageOf([{ id: 'b1', name: 'Tower A', wing: null, flatCount: 1, createdAt: '2024-01-01T00:00:00Z' }]);
const flats = pageOf([{ id: 'f1', buildingId: 'b1', buildingName: 'Tower A', identifier: 'A-101', floor: 1, areaSqFt: null }]);

function stub(onPost: (req: RecordedRequest) => { status: number; body?: unknown } = () => ({ status: 201, body: aRequest() })) {
  return stubFetch((req) => {
    if (req.method === 'POST') return onPost(req);
    if (req.url.startsWith('/api/v1/buildings/b1/flats')) return { status: 200, body: flats };
    if (req.url.startsWith('/api/v1/buildings')) return { status: 200, body: buildings };
    return { status: 404 };
  });
}

const posts = (calls: RecordedRequest[]): RecordedRequest[] => calls.filter((c) => c.method === 'POST');

async function chooseFlat(user: ReturnType<typeof userEvent.setup>): Promise<void> {
  await screen.findByRole('option', { name: 'Tower A' });
  await user.selectOptions(screen.getByRole('combobox', { name: /^Building/ }), 'b1');
  await screen.findByRole('option', { name: 'A-101 · Floor 1' });
  await user.selectOptions(screen.getByRole('combobox', { name: /^Flat/ }), 'f1');
}

afterEach(() => {
  vi.unstubAllGlobals();
});

describe('RaiseRequestDialog', () => {
  it('blocks a blank description with an associated error and counter (Req 7.2, 19.4)', async () => {
    const calls = stub();
    const user = userEvent.setup();
    renderWithProviders(<RaiseRequestDialog open onOpenChange={() => undefined} />);

    const description = screen.getByLabelText(/^What needs fixing/);
    expect(description).toHaveAccessibleDescription('0 of 2,000 characters');
    await user.click(screen.getByRole('radio', { name: /Common area/ }));
    await user.click(screen.getByRole('button', { name: 'Raise request' }));

    expect(await screen.findByText('Describe the issue.')).toBeInTheDocument();
    expect(description).toHaveAttribute('aria-invalid', 'true');
    expect(description).toHaveAccessibleDescription('Describe the issue. (0 of 2,000 characters)');
    expect(posts(calls)).toHaveLength(0);

    await user.type(description, 'Leak');
    expect(description).toHaveAccessibleDescription('4 of 2,000 characters');
  });

  it('posts a common-area request with no flat and closes on success (Req 7.1)', async () => {
    const calls = stub();
    const onOpenChange = vi.fn();
    const onRaised = vi.fn();
    const user = userEvent.setup();
    renderWithProviders(<RaiseRequestDialog open onOpenChange={onOpenChange} onRaised={onRaised} />);

    await user.click(screen.getByRole('radio', { name: /Common area/ }));
    expect(screen.queryByRole('combobox', { name: /^Building/ })).not.toBeInTheDocument();
    await user.type(screen.getByLabelText(/^What needs fixing/), '  Lift on floor 3 is stuck  ');
    await user.click(screen.getByRole('button', { name: 'Raise request' }));

    await waitFor(() => expect(onOpenChange).toHaveBeenCalledWith(false));
    expect(onRaised).toHaveBeenCalled();
    expect(posts(calls)).toEqual([
      {
        method: 'POST',
        url: '/api/v1/maintenance-requests',
        body: { flatId: null, commonArea: true, description: 'Lift on floor 3 is stuck' },
      },
    ]);
    expect(await screen.findByText('Maintenance request raised.')).toBeInTheDocument();
  });

  it('requires a flat for a flat request and posts the chosen flat', async () => {
    const calls = stub();
    const onOpenChange = vi.fn();
    const user = userEvent.setup();
    renderWithProviders(<RaiseRequestDialog open onOpenChange={onOpenChange} />);

    expect(screen.getByRole('radio', { name: /A flat/ })).toBeChecked();
    await user.type(screen.getByLabelText(/^What needs fixing/), 'Tap leaking');
    await user.click(screen.getByRole('button', { name: 'Raise request' }));
    expect(await screen.findByText('Choose a building.')).toBeInTheDocument();
    expect(posts(calls)).toHaveLength(0);

    await chooseFlat(user);
    await user.click(screen.getByRole('button', { name: 'Raise request' }));

    await waitFor(() => expect(onOpenChange).toHaveBeenCalledWith(false));
    expect(posts(calls)[0]?.body).toEqual({ flatId: 'f1', commonArea: false, description: 'Tap leaking' });
  });

  it('maps server field errors onto the description and flat fields', async () => {
    stub(() => ({
      status: 400,
      body: {
        status: 400,
        title: 'Validation failed',
        errors: [
          { field: 'description', message: 'Use at most 2000 characters.' },
          { field: 'flatId', message: 'You can only raise requests for a flat you are associated with.' },
        ],
      },
    }));
    const onOpenChange = vi.fn();
    const user = userEvent.setup();
    renderWithProviders(<RaiseRequestDialog open onOpenChange={onOpenChange} />);

    await user.type(screen.getByLabelText(/^What needs fixing/), 'Tap leaking');
    await chooseFlat(user);
    await user.click(screen.getByRole('button', { name: 'Raise request' }));

    expect(await screen.findByText('You can only raise requests for a flat you are associated with.')).toBeInTheDocument();
    expect(screen.getByRole('combobox', { name: /^Flat/ })).toHaveAttribute('aria-invalid', 'true');
    expect(screen.getByLabelText(/^What needs fixing/)).toHaveAttribute('aria-invalid', 'true');
    expect(within(screen.getByRole('dialog')).queryByRole('alert')).not.toBeInTheDocument();
    expect(onOpenChange).not.toHaveBeenCalled();
  });

  it('shows a general alert when the failure is not about a field', async () => {
    stub(() => ({ status: 403, body: { status: 403, title: 'Forbidden' } }));
    const user = userEvent.setup();
    renderWithProviders(<RaiseRequestDialog open onOpenChange={() => undefined} />);

    await user.click(screen.getByRole('radio', { name: /Common area/ }));
    await user.type(screen.getByLabelText(/^What needs fixing/), 'Lift stuck');
    await user.click(screen.getByRole('button', { name: 'Raise request' }));

    expect(await screen.findByText('You do not have permission to do that.')).toBeInTheDocument();
  });
});
