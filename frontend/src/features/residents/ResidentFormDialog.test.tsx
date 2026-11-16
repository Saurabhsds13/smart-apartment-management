import { screen, waitFor } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { afterEach, describe, expect, it, vi } from 'vitest';
import { renderWithProviders, stubFetch } from '@/features/property/test-utils';
import { ResidentFormDialog } from './ResidentFormDialog';
import type { Resident, ResidentRelation } from './api';

const USER_ID = '3f2b8c1e-4a5d-4e6f-8a9b-0c1d2e3f4a5b';

const owner: Resident = {
  id: 'a-owner',
  flatId: 'f1',
  flatIdentifier: 'A-101',
  buildingName: 'Tower A',
  userId: 'u-owner',
  fullName: 'Asha Rao',
  email: 'asha@example.com',
  relation: 'OWNER',
  parentAssociationId: null,
  startAt: '2024-01-01T00:00:00Z',
  endAt: null,
  active: true,
};

function renderDialog(
  props: { relations?: ReadonlyArray<ResidentRelation>; households?: ReadonlyArray<Resident>; onOpenChange?: (o: boolean) => void } = {},
) {
  return renderWithProviders(
    <ResidentFormDialog
      open
      onOpenChange={props.onOpenChange ?? (() => undefined)}
      flatId="f1"
      flatLabel="Flat A-101"
      relations={props.relations ?? ['OWNER', 'TENANT', 'FAMILY']}
      households={props.households ?? [owner]}
    />,
  );
}

afterEach(() => {
  vi.unstubAllGlobals();
});

describe('ResidentFormDialog', () => {
  it('requires a user id and associates the error with the field (Req 19.4)', async () => {
    const calls = stubFetch(() => ({ status: 500 }));
    const user = userEvent.setup();
    renderDialog();

    const userId = screen.getByLabelText(/User ID/);
    await user.click(screen.getByRole('button', { name: 'Add resident' }));

    expect(await screen.findByText("Enter the person's user ID.")).toBeInTheDocument();
    expect(userId).toHaveAttribute('aria-invalid', 'true');
    expect(userId).toHaveAccessibleErrorMessage("Enter the person's user ID.");
    expect(calls).toHaveLength(0);
  });

  it('rejects a user id that is not a UUID', async () => {
    const calls = stubFetch(() => ({ status: 500 }));
    const user = userEvent.setup();
    renderDialog();

    await user.type(screen.getByLabelText(/User ID/), 'not-a-uuid');
    await user.click(screen.getByRole('button', { name: 'Add resident' }));

    expect(await screen.findByText('Enter a valid user ID (a UUID).')).toBeInTheDocument();
    expect(calls).toHaveLength(0);
  });

  it('requires a household for a family member when several are possible', async () => {
    const tenant: Resident = { ...owner, id: 'a-tenant', userId: 'u-tenant', fullName: 'Ravi K', relation: 'TENANT' };
    const calls = stubFetch(() => ({ status: 500 }));
    const user = userEvent.setup();
    renderDialog({ households: [owner, tenant] });

    await user.type(screen.getByLabelText(/User ID/), USER_ID);
    await user.selectOptions(screen.getByLabelText(/Relation/), 'FAMILY');
    const household = screen.getByLabelText(/Belongs to household/);
    expect(screen.getByRole('option', { name: 'Asha Rao (Owner)' })).toBeInTheDocument();
    expect(screen.getByRole('option', { name: 'Ravi K (Tenant)' })).toBeInTheDocument();
    await user.click(screen.getByRole('button', { name: 'Add resident' }));

    expect(await screen.findByText('Choose the owner or tenant this family member belongs to.')).toBeInTheDocument();
    expect(household).toHaveAttribute('aria-invalid', 'true');
    expect(calls).toHaveLength(0);
  });

  it('posts a family member with the chosen parent association and closes on success', async () => {
    const calls = stubFetch(() => ({
      status: 201,
      body: { ...owner, id: 'a-new', userId: USER_ID, fullName: 'Meera Rao', relation: 'FAMILY', parentAssociationId: 'a-owner' },
    }));
    const onOpenChange = vi.fn();
    const user = userEvent.setup();
    renderDialog({ relations: ['FAMILY'], onOpenChange });

    await user.type(screen.getByLabelText(/User ID/), ` ${USER_ID} `);
    await user.click(screen.getByRole('button', { name: 'Add resident' }));

    await waitFor(() => expect(onOpenChange).toHaveBeenCalledWith(false));
    expect(calls).toEqual([
      {
        method: 'POST',
        url: '/api/v1/flats/f1/residents',
        body: { userId: USER_ID, relation: 'FAMILY', parentAssociationId: 'a-owner' },
      },
    ]);
  });

  it('maps server field errors onto the matching fields', async () => {
    stubFetch(() => ({
      status: 400,
      body: {
        status: 400,
        title: 'Validation failed',
        errors: [{ field: 'relation', message: 'This flat already has an active tenant. End the current tenancy first.' }],
      },
    }));
    const user = userEvent.setup();
    renderDialog();

    await user.type(screen.getByLabelText(/User ID/), USER_ID);
    const relation = screen.getByLabelText(/Relation/);
    await user.selectOptions(relation, 'TENANT');
    await user.click(screen.getByRole('button', { name: 'Add resident' }));

    expect(
      await screen.findByText('This flat already has an active tenant. End the current tenancy first.'),
    ).toBeInTheDocument();
    expect(relation).toHaveAttribute('aria-invalid', 'true');
    // Shown once, on the field, not duplicated as a form-level alert.
    expect(screen.getAllByText('This flat already has an active tenant. End the current tenancy first.')).toHaveLength(1);
  });

  it('maps a not-a-member error onto the user id field', async () => {
    stubFetch(() => ({
      status: 400,
      body: { status: 400, errors: [{ field: 'userId', message: 'This person is not a member of this society.' }] },
    }));
    const user = userEvent.setup();
    renderDialog();

    const userId = screen.getByLabelText(/User ID/);
    await user.type(userId, USER_ID);
    await user.click(screen.getByRole('button', { name: 'Add resident' }));

    expect(await screen.findByText('This person is not a member of this society.')).toBeInTheDocument();
    expect(userId).toHaveAttribute('aria-invalid', 'true');
  });
});
