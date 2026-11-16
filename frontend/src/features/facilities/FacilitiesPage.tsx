import { useEffect, useState } from 'react';
import { PageHeader } from '@/components/PageHeader';
import { Pagination } from '@/components/Pagination';
import {
  Button,
  EmptyState,
  ErrorState,
  SkeletonText,
  Table,
  TableBody,
  TableCell,
  TableHead,
  TableHeaderCell,
  TableRow,
  useToast,
} from '@/components/ui';
import { ApiError } from '@/lib';
import { useFacilityAccess } from './access';
import { type Facility, APPROVAL_POLICY_LABELS, dailyHoursText, useFacilities, useSaveFacility } from './api';
import { toFacilityInput, facilityToForm } from './schemas';
import { FacilityFormDialog } from './FacilityFormDialog';
import { RequestBookingDialog } from './RequestBookingDialog';

/**
 * Facilities of the society and their booking rules (Req 12.1, RD7). Configurers add, edit, and
 * activate/deactivate; anyone who can book sees a "Book" button on active facilities. The server
 * authorizes every call and non-configurers only ever see active facilities (UX only; Req 17.1).
 */
export function FacilitiesPage(): JSX.Element {
  const access = useFacilityAccess();

  useEffect(() => {
    document.title = 'Facilities \u00B7 Societix';
  }, []);

  if (!access.canView) {
    return (
      <section className="mx-auto max-w-5xl">
        <ErrorState title="No access to facilities" description="Ask your society administrator if you need it." />
      </section>
    );
  }
  return <FacilitiesList access={access} />;
}

function FacilitiesList({ access }: { access: ReturnType<typeof useFacilityAccess> }): JSX.Element {
  const [page, setPage] = useState(0);
  const [formOpen, setFormOpen] = useState(false);
  const [editing, setEditing] = useState<Facility | undefined>(undefined);
  const [booking, setBooking] = useState<Facility | undefined>(undefined);
  // Configurers may see inactive facilities too; residents are already limited by the server.
  const facilities = useFacilities('', false, page, access.canView);
  const data = facilities.data;

  const openAdd = (): void => {
    setEditing(undefined);
    setFormOpen(true);
  };
  const openEdit = (f: Facility): void => {
    setEditing(f);
    setFormOpen(true);
  };

  const addButton = access.canConfigure ? <Button onClick={openAdd}>Add facility</Button> : undefined;

  return (
    <section aria-labelledby="facilities-heading" className="mx-auto max-w-5xl">
      <PageHeader
        headingId="facilities-heading"
        title="Facilities"
        description="Bookable facilities in your society and their rules. Times are shown in IST."
        actions={addButton}
      />

      {facilities.isLoading ? (
        <SkeletonText lines={5} label={'Loading facilities\u2026'} />
      ) : facilities.isError ? (
        <ErrorState description="We could not load facilities." onRetry={() => void facilities.refetch()} />
      ) : !data || data.content.length === 0 ? (
        <EmptyState
          title="No facilities yet"
          description={access.canConfigure ? 'Add a facility, such as the clubhouse, so residents can book it.' : 'Facilities will show up here.'}
          action={addButton}
        />
      ) : (
        <>
          <Table caption="Facilities in your society">
            <TableHead>
              <TableRow>
                <TableHeaderCell>Facility</TableHeaderCell>
                <TableHeaderCell>Approval</TableHeaderCell>
                <TableHeaderCell className="text-right">Capacity</TableHeaderCell>
                <TableHeaderCell>Daily hours</TableHeaderCell>
                <TableHeaderCell>Status</TableHeaderCell>
                <TableHeaderCell><span className="sr-only">Actions</span></TableHeaderCell>
              </TableRow>
            </TableHead>
            <TableBody>
              {data.content.map((f) => (
                <FacilityRow
                  key={f.id}
                  facility={f}
                  access={access}
                  onEdit={() => openEdit(f)}
                  onBook={() => setBooking(f)}
                />
              ))}
            </TableBody>
          </Table>
          <Pagination
            label="Facility pages"
            page={data.page}
            totalPages={data.totalPages}
            totalElements={data.totalElements}
            onPageChange={setPage}
          />
        </>
      )}

      {access.canConfigure && (
        <FacilityFormDialog
          open={formOpen}
          onOpenChange={setFormOpen}
          facility={editing}
          onSaved={() => setPage(0)}
        />
      )}
      {booking && (
        <RequestBookingDialog
          open={Boolean(booking)}
          onOpenChange={(o) => !o && setBooking(undefined)}
          facility={booking}
        />
      )}
    </section>
  );
}

function FacilityRow({
  facility: f,
  access,
  onEdit,
  onBook,
}: {
  facility: Facility;
  access: ReturnType<typeof useFacilityAccess>;
  onEdit: () => void;
  onBook: () => void;
}): JSX.Element {
  const { toast } = useToast();
  const save = useSaveFacility();

  const toggleActive = (): void => {
    save.mutate(
      { id: f.id, input: toFacilityInput({ ...facilityToForm(f), active: !f.active }), active: !f.active },
      {
        onSuccess: (updated) =>
          toast({ tone: 'success', description: updated.active ? `"${updated.name}" activated.` : `"${updated.name}" deactivated.` }),
        onError: (error) =>
          toast({
            tone: 'danger',
            description:
              error instanceof ApiError && error.status === 403
                ? 'You do not have permission to do that.'
                : 'We could not update the facility. Please try again.',
          }),
      },
    );
  };

  return (
    <TableRow>
      <TableCell>
        <span className="font-medium text-[var(--color-text-primary)]">{f.name}</span>
      </TableCell>
      <TableCell>{APPROVAL_POLICY_LABELS[f.approvalPolicy]}</TableCell>
      <TableCell className="text-right tabular-nums">{f.capacity.toLocaleString('en-IN')}</TableCell>
      <TableCell className="whitespace-nowrap">{dailyHoursText(f.bookableWindow)}</TableCell>
      <TableCell>{f.active ? 'Active' : 'Inactive'}</TableCell>
      <TableCell>
        <div className="flex flex-wrap justify-end gap-2">
          {access.canManageBookings && f.active && (
            <Button size="sm" onClick={onBook}>
              Book
            </Button>
          )}
          {access.canConfigure && (
            <>
              <Button size="sm" variant="secondary" onClick={onEdit}>
                Edit
              </Button>
              <Button
                size="sm"
                variant={f.active ? 'ghost' : 'secondary'}
                isLoading={save.isPending}
                onClick={toggleActive}
              >
                {f.active ? 'Deactivate' : 'Activate'}
              </Button>
            </>
          )}
        </div>
      </TableCell>
    </TableRow>
  );
}
