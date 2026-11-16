import { screen, waitFor } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { afterEach, describe, expect, it, vi } from 'vitest';
import { BuildingFormDialog } from './BuildingFormDialog';
import { renderWithProviders, stubFetch } from './test-utils';

afterEach(() => {
  vi.unstubAllGlobals();
});

describe('BuildingFormDialog', () => {
  it('shows an associated error and does not submit when the name is blank (Req 4.2, 19.4)', async () => {
    const calls = stubFetch(() => ({ status: 500 }));
    const user = userEvent.setup();
    renderWithProviders(<BuildingFormDialog open onOpenChange={() => undefined} />);

    const name = screen.getByLabelText(/Building name/);
    expect(name).toHaveFocus();
    await user.click(screen.getByRole('button', { name: 'Add building' }));

    expect(await screen.findByText('Enter a building name.')).toBeInTheDocument();
    expect(name).toHaveAttribute('aria-invalid', 'true');
    expect(name).toHaveAccessibleDescription('Enter a building name.');
    expect(name).toHaveAccessibleErrorMessage('Enter a building name.');
    expect(calls).toHaveLength(0);
  });

  it('rejects a name over 100 characters', async () => {
    stubFetch(() => ({ status: 500 }));
    const user = userEvent.setup();
    renderWithProviders(<BuildingFormDialog open onOpenChange={() => undefined} />);

    await user.type(screen.getByLabelText(/Building name/), 'x'.repeat(101));
    await user.click(screen.getByRole('button', { name: 'Add building' }));

    expect(await screen.findByText('Use 100 characters or fewer.')).toBeInTheDocument();
  });

  it('posts trimmed values (empty wing as null) and closes on success', async () => {
    const calls = stubFetch(() => ({
      status: 201,
      body: { id: 'b1', name: 'Tower A', wing: null, flatCount: 0, createdAt: '2024-01-01T00:00:00Z' },
    }));
    const onOpenChange = vi.fn();
    const user = userEvent.setup();
    renderWithProviders(<BuildingFormDialog open onOpenChange={onOpenChange} />);

    await user.type(screen.getByLabelText(/Building name/), '  Tower A  ');
    await user.click(screen.getByRole('button', { name: 'Add building' }));

    await waitFor(() => expect(onOpenChange).toHaveBeenCalledWith(false));
    expect(calls).toEqual([{ method: 'POST', url: '/api/v1/buildings', body: { name: 'Tower A', wing: null } }]);
  });

  it('applies server field errors to the matching field', async () => {
    stubFetch(() => ({
      status: 400,
      body: { status: 400, title: 'Validation failed', errors: [{ field: 'name', message: 'Name already used.' }] },
    }));
    const user = userEvent.setup();
    renderWithProviders(<BuildingFormDialog open onOpenChange={() => undefined} />);

    const name = screen.getByLabelText(/Building name/);
    await user.type(name, 'Tower A');
    await user.click(screen.getByRole('button', { name: 'Add building' }));

    expect(await screen.findByText('Name already used.')).toBeInTheDocument();
    expect(name).toHaveAttribute('aria-invalid', 'true');
  });
});
