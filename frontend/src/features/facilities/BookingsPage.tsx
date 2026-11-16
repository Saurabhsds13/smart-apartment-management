import { useEffect, useMemo, useState } from 'react';
import { useSearchParams } from 'react-router-dom';
import { ConfirmDialog } from '@/components/ConfirmDialog';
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
import { ApiError, cn, describeApiError, formatDateTimeIst } from '@/lib';
import { useFacilityAccess } from './access';
import {
  type Booking,
  type BookingFilter,
  BOOKING_STATUS_LABELS,
  useBookingAction,
  useBookings,
} from './api';

const FILTERS: ReadonlyArray<{ value: BookingFilter; label: string }> = [
  { value: 'ALL', label: 'All' },
  { value: 'PENDING', label: BOOKING_STATUS_LABELS.PENDING },
  { value: 'CONFIRMED', label: BOOKING_STATUS_LABELS.CONFIRMED },
  { value: 'REJECTED', label: BOOKING_STATUS_LABELS.REJECTED },
  { value: 'CANCELLED', label: BOOKING_STATUS_LABELS.CANCELLED },
  { value: 'NO_SHOW', label: BOOKING_STATUS_LABELS.NO_SHOW },
];

function isFilter(value: string | null): value is BookingFilter {
  return value !== null && FILTERS.some((f) => f.value === value);
}

/**
 * Bookings of the society (Req 12.2-12.5, 12.9-12.11). Managers see every booking; residents see
 * their flats' and requested ones (the server filters). Row actions are role-aware: approve/reject
 * a pending booking, cancel a future holding booking, mark a passed confirmed booking a no-show.
 * The "?status=PENDING" shortcut gives managers an approval queue. UX only; the server authorizes.
 */
export function BookingsPage(): JSX.Element {
  const access = useFacilityAccess();

  useEffect(() => {
    document.title = 'Bookings \u00B7 Societix';
  }, []);

  if (!access.canView) {
    return (
      <section className="mx-auto max-w-5xl">
        <ErrorState title="No access to bookings" description="Ask your society administrator if you need it." />
      </section>
    );
  }
  return <BookingsList access={access} />;
}

function BookingsList({ access }: { access: ReturnType<typeof useFacilityAccess> }): JSX.Element {
  const [searchParams, setSearchParams] = useSearchParams();
  const urlStatus = searchParams.get('status');
  const filter: BookingFilter = isFilter(urlStatus) ? urlStatus : 'ALL';
  const [page, setPage] = useState(0);
  const list = useBookings(filter, '', page, access.canView);
  const data = list.data;

  const changeFilter = (next: BookingFilter): void => {
    setPage(0);
    setSearchParams(next === 'ALL' ? {} : { status: next }, { replace: true });
  };

  const approvalQueue = access.canApprove ? (
    <Button variant="secondary" onClick={() => changeFilter('PENDING')}>
      Approval queue
    </Button>
  ) : undefined;
  const filterLabel = FILTERS.find((f) => f.value === filter)?.label ?? 'All';

  return (
    <section aria-labelledby="bookings-heading" className="mx-auto max-w-5xl">
      <PageHeader
        headingId="bookings-heading"
        title="Bookings"
        description={
          access.canApprove
            ? 'Every booking in your society. Approve, reject, cancel, or record a no-show.'
            : 'Bookings for your flats and the ones you requested.'
        }
        actions={approvalQueue}
      />

      <div
        role="group"
        aria-label="Filter by status"
        className="mb-4 inline-flex flex-wrap rounded-md border border-[var(--color-border-strong)] p-0.5"
      >
        {FILTERS.map((f) => (
          <button
            key={f.value}
            type="button"
            aria-pressed={filter === f.value}
            onClick={() => changeFilter(f.value)}
            className={cn(
              'rounded px-3 py-1.5 text-sm font-medium transition-colors',
              'focus-visible:outline-2 focus-visible:outline-offset-2 focus-visible:outline-[var(--color-focus-ring)]',
              filter === f.value
                ? 'bg-[var(--color-accent-subtle)] text-[var(--color-accent-active)] underline underline-offset-4'
                : 'text-[var(--color-text-secondary)] hover:bg-[var(--color-surface-sunken)]',
            )}
          >
            {f.label}
          </button>
        ))}
      </div>

      {list.isLoading ? (
        <SkeletonText lines={5} label={'Loading bookings\u2026'} />
      ) : list.isError ? (
        <ErrorState description="We could not load bookings." onRetry={() => void list.refetch()} />
      ) : !data || data.content.length === 0 ? (
        filter === 'ALL' ? (
          <EmptyState title="No bookings yet" description="Bookings will show up here once facilities are booked." />
        ) : (
          <EmptyState title={`No ${filterLabel.toLowerCase()} bookings`} description="Try another status filter." />
        )
      ) : (
        <>
          <Table caption={filter === 'ALL' ? 'Bookings in your society' : `${filterLabel} bookings`}>
            <TableHead>
              <TableRow>
                <TableHeaderCell>Facility</TableHeaderCell>
                <TableHeaderCell>Flat</TableHeaderCell>
                <TableHeaderCell>When (IST)</TableHeaderCell>
                <TableHeaderCell className="text-right">Attendees</TableHeaderCell>
                <TableHeaderCell>Status</TableHeaderCell>
                <TableHeaderCell><span className="sr-only">Actions</span></TableHeaderCell>
              </TableRow>
            </TableHead>
            <TableBody>
              {data.content.map((b) => (
                <BookingRow key={b.id} booking={b} access={access} onConflict={() => void list.refetch()} />
              ))}
            </TableBody>
          </Table>
          <Pagination
            label="Booking pages"
            page={data.page}
            totalPages={data.totalPages}
            totalElements={data.totalElements}
            onPageChange={setPage}
          />
        </>
      )}
    </section>
  );
}

function flatText(b: Booking): string {
  if (b.flatIdentifier && b.buildingName) return `${b.buildingName} \u00B7 Flat ${b.flatIdentifier}`;
  return b.flatIdentifier ? `Flat ${b.flatIdentifier}` : 'A flat';
}

type Confirm = { action: 'cancel' | 'no-show' } | null;

function BookingRow({
  booking: b,
  access,
  onConflict,
}: {
  booking: Booking;
  access: ReturnType<typeof useFacilityAccess>;
  onConflict: () => void;
}): JSX.Element {
  const { toast } = useToast();
  const act = useBookingAction();
  const [confirm, setConfirm] = useState<Confirm>(null);

  const canApprove = access.canApprove && b.status === 'PENDING';
  const canCancel = access.canCancel(b);
  const canNoShow = access.canMarkNoShow(b);
  const timeOnly = useMemo(() => ({ intl: { hour: 'numeric', minute: '2-digit' } as Intl.DateTimeFormatOptions }), []);

  const run = (action: 'approve' | 'reject' | 'cancel' | 'no-show', success: string): void => {
    act.mutate(
      { id: b.id, action },
      {
        onSuccess: () => {
          setConfirm(null);
          toast({ tone: 'success', description: success });
        },
        onError: (error) => {
          setConfirm(null);
          // 409 means someone else already moved this booking; refetch to show the live state.
          if (error instanceof ApiError && error.status === 409) onConflict();
          toast({ tone: 'danger', description: describeApiError(error) });
        },
      },
    );
  };

  return (
    <TableRow>
      <TableCell>
        <span className="font-medium text-[var(--color-text-primary)]">{b.facilityName}</span>
      </TableCell>
      <TableCell>{flatText(b)}</TableCell>
      <TableCell className="whitespace-nowrap">
        <time dateTime={b.startAt}>{formatDateTimeIst(b.startAt)}</time>
        {' \u2013 '}
        <time dateTime={b.endAt}>{formatDateTimeIst(b.endAt, timeOnly)}</time>
      </TableCell>
      <TableCell className="text-right tabular-nums">{b.attendees}</TableCell>
      <TableCell>{BOOKING_STATUS_LABELS[b.status]}</TableCell>
      <TableCell>
        <div className="flex flex-wrap justify-end gap-2">
          {canApprove && (
            <>
              <Button size="sm" isLoading={act.isPending} onClick={() => run('approve', 'Booking approved.')}>
                Approve
              </Button>
              <Button size="sm" variant="secondary" isLoading={act.isPending} onClick={() => run('reject', 'Booking rejected.')}>
                Reject
              </Button>
            </>
          )}
          {canCancel && (
            <Button size="sm" variant="ghost" onClick={() => setConfirm({ action: 'cancel' })}>
              Cancel
            </Button>
          )}
          {canNoShow && (
            <Button size="sm" variant="ghost" onClick={() => setConfirm({ action: 'no-show' })}>
              Mark no-show
            </Button>
          )}
        </div>
        {/* Dialogs portal to the document body, so rendering them here keeps valid table markup. */}
        <ConfirmDialog
          open={confirm?.action === 'cancel'}
          onOpenChange={(o) => !o && setConfirm(null)}
          title="Cancel this booking?"
          description="The window is released so others can book it. This cannot be undone."
          confirmLabel="Cancel booking"
          isPending={act.isPending}
          onConfirm={() => run('cancel', 'Booking cancelled.')}
        />
        <ConfirmDialog
          open={confirm?.action === 'no-show'}
          onOpenChange={(o) => !o && setConfirm(null)}
          title="Mark this booking a no-show?"
          description="Record that the booking was confirmed but no one showed up."
          confirmLabel="Mark no-show"
          tone="primary"
          isPending={act.isPending}
          onConfirm={() => run('no-show', 'Booking marked as a no-show.')}
        />
      </TableCell>
    </TableRow>
  );
}
