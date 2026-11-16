import { useEffect, useState } from 'react';
import { Link } from 'react-router-dom';
import { PageHeader } from '@/components/PageHeader';
import { Pagination } from '@/components/Pagination';
import { Button, EmptyState, ErrorState, SkeletonText } from '@/components/ui';
import { cn, formatDateTimeIst } from '@/lib';
import { useMaintenanceAccess } from './access';
import { type MaintenanceFilter, type MaintenanceRequest, STATUS_LABELS, locationText, useMaintenanceRequests } from './api';
import { StatusBadge, previewDescription } from './MaintenanceParts';
import { RaiseRequestDialog } from './RaiseRequestDialog';

const FILTERS: ReadonlyArray<{ value: MaintenanceFilter; label: string }> = [
  { value: 'ALL', label: 'All' },
  { value: 'OPEN', label: STATUS_LABELS.OPEN },
  { value: 'ASSIGNED', label: STATUS_LABELS.ASSIGNED },
  { value: 'IN_PROGRESS', label: STATUS_LABELS.IN_PROGRESS },
  { value: 'RESOLVED', label: STATUS_LABELS.RESOLVED },
];

/**
 * Maintenance requests, newest first (Req 7.1, 7.3, 7.5). Managers see every request
 * of the society; everyone else sees the ones they raised or are assigned (the server
 * filters). Raising is shown only with MAINTENANCE_REQUEST_RAISE (UX only; Req 17.1).
 */
export function MaintenancePage(): JSX.Element {
  const access = useMaintenanceAccess();

  useEffect(() => {
    document.title = 'Maintenance · Societix';
  }, []);

  if (!access.canView) {
    return (
      <section className="mx-auto max-w-4xl">
        <ErrorState title="No access to maintenance" description="Ask your society administrator if you need it." />
      </section>
    );
  }
  return <MaintenanceList canRaise={access.canRaise} isManager={access.isManager} />;
}

function MaintenanceList({ canRaise, isManager }: { canRaise: boolean; isManager: boolean }): JSX.Element {
  const [filter, setFilter] = useState<MaintenanceFilter>('ALL');
  const [page, setPage] = useState(0);
  const [raiseOpen, setRaiseOpen] = useState(false);
  const list = useMaintenanceRequests(filter, page);
  const data = list.data;

  const changeFilter = (next: MaintenanceFilter): void => {
    setFilter(next);
    setPage(0);
  };

  const raiseButton = canRaise ? <Button onClick={() => setRaiseOpen(true)}>Raise request</Button> : undefined;
  const filterLabel = FILTERS.find((f) => f.value === filter)?.label ?? 'All';

  return (
    <section aria-labelledby="maintenance-heading" className="mx-auto max-w-4xl">
      <PageHeader
        headingId="maintenance-heading"
        title="Maintenance"
        description={
          isManager
            ? 'Every maintenance request in your society, newest first.'
            : 'Requests you raised or that are assigned to you, newest first.'
        }
        actions={raiseButton}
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
        <SkeletonText lines={5} label="Loading maintenance requests…" />
      ) : list.isError ? (
        <ErrorState description="We could not load maintenance requests." onRetry={() => void list.refetch()} />
      ) : !data || data.content.length === 0 ? (
        filter === 'ALL' ? (
          <EmptyState
            title="No maintenance requests yet"
            description={canRaise ? 'Raise one when something in your flat or a common area needs fixing.' : 'Requests will show up here.'}
            action={raiseButton}
          />
        ) : (
          <EmptyState title={`No requests with status "${filterLabel}"`} description="Try another status filter." />
        )
      ) : (
        <>
          <ul aria-label={filter === 'ALL' ? 'Maintenance requests' : `${filterLabel} maintenance requests`} className="flex flex-col gap-3">
            {data.content.map((r) => (
              <RequestItem key={r.id} request={r} />
            ))}
          </ul>
          <Pagination
            label="Maintenance request pages"
            page={data.page}
            totalPages={data.totalPages}
            totalElements={data.totalElements}
            onPageChange={setPage}
          />
        </>
      )}

      {canRaise && (
        <RaiseRequestDialog
          open={raiseOpen}
          onOpenChange={setRaiseOpen}
          onRaised={() => {
            setFilter('ALL');
            setPage(0);
          }}
        />
      )}
    </section>
  );
}

function RequestItem({ request: r }: { request: MaintenanceRequest }): JSX.Element {
  const headingId = `maintenance-${r.id}`;
  return (
    <li>
      <article
        aria-labelledby={headingId}
        className="rounded-lg border border-[var(--color-border)] bg-[var(--color-surface)] px-4 py-3"
      >
        <div className="flex flex-wrap items-center gap-x-3 gap-y-1">
          <h2 id={headingId} className="text-base font-semibold text-[var(--color-text-primary)]">
            <Link
              to={`/maintenance/${r.id}`}
              className="hover:underline focus-visible:outline-2 focus-visible:outline-offset-2 focus-visible:outline-[var(--color-focus-ring)]"
            >
              {locationText(r)}
            </Link>
          </h2>
          <StatusBadge status={r.status} />
        </div>
        <p className="mt-1 break-words text-sm text-[var(--color-text-primary)]">{previewDescription(r.description)}</p>
        <dl className="mt-2 grid gap-x-4 gap-y-1 text-xs text-[var(--color-text-secondary)] sm:grid-cols-3">
          <div>
            <dt className="inline">Raised by: </dt>
            <dd className="inline">{r.requestedByName ?? 'A society member'}</dd>
          </div>
          <div>
            <dt className="inline">Assigned to: </dt>
            <dd className="inline">{r.assigneeName ?? (r.assigneeUserId ? 'A staff member' : 'Not assigned')}</dd>
          </div>
          <div>
            <dt className="inline">Raised: </dt>
            <dd className="inline">
              <time dateTime={r.createdAt}>{formatDateTimeIst(r.createdAt)}</time>
            </dd>
          </div>
        </dl>
      </article>
    </li>
  );
}
