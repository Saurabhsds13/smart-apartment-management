import { useEffect, useState, type ReactNode } from 'react';
import { Link, useParams } from 'react-router-dom';
import { ConfirmDialog } from '@/components/ConfirmDialog';
import { PageHeader } from '@/components/PageHeader';
import { Button, ErrorState, SkeletonText, useToast } from '@/components/ui';
import { ApiError, describeApiError, formatDateTimeIst } from '@/lib';
import { useMaintenanceAccess } from './access';
import { type MaintenanceRequest, locationText, useMaintenanceRequest, useUpdateMaintenanceStatus } from './api';
import { AssignRequestDialog } from './AssignRequestDialog';
import { MaintenanceAttachments } from './MaintenanceAttachments';
import { StatusBadge } from './MaintenanceParts';

/** A user-facing message for a failed status change; 409 means the status moved on (Req 7.5). */
export function describeStatusError(error: unknown): string {
  if (error instanceof ApiError && error.status === 409) {
    return `${error.problem?.detail ?? 'This status change is not allowed right now.'} The request has been reloaded.`;
  }
  return describeApiError(error);
}

/**
 * One maintenance request with its lifecycle actions (Req 7.3, 7.5): managers assign or
 * reassign until it is resolved; managers or the assigned staff member start work and
 * mark it resolved. Out-of-scope ids are a 404 from the server (Req 7.7).
 */
export function MaintenanceDetailPage(): JSX.Element {
  const { requestId = '' } = useParams();
  const request = useMaintenanceRequest(requestId);
  const r = request.data;

  useEffect(() => {
    document.title = 'Maintenance request · Societix';
  }, []);

  const breadcrumb = (
    <Link to="/maintenance" className="font-medium text-[var(--color-accent)] hover:underline">
      Maintenance
    </Link>
  );

  if (request.isLoading) {
    return (
      <section className="mx-auto max-w-3xl">
        <SkeletonText lines={5} label="Loading maintenance request…" />
      </section>
    );
  }
  if (request.isError || !r) {
    const notFound = request.error instanceof ApiError && request.error.status === 404;
    return (
      <section className="mx-auto max-w-3xl">
        <div className="mb-4 text-sm">{breadcrumb}</div>
        <ErrorState
          title={notFound ? 'Request not found' : 'Something went wrong'}
          description={notFound ? 'It may not be visible to you, or it no longer exists.' : 'We could not load this request.'}
          {...(notFound ? {} : { onRetry: () => void request.refetch() })}
        />
      </section>
    );
  }
  return <RequestDetail request={r} breadcrumb={breadcrumb} onConflict={() => void request.refetch()} />;
}

function RequestDetail({
  request: r,
  breadcrumb,
  onConflict,
}: {
  request: MaintenanceRequest;
  breadcrumb: ReactNode;
  onConflict: () => void;
}): JSX.Element {
  const { toast } = useToast();
  const access = useMaintenanceAccess();
  const updateStatus = useUpdateMaintenanceStatus(r.id);
  const [assignOpen, setAssignOpen] = useState(false);
  const [resolveOpen, setResolveOpen] = useState(false);

  const canAssign = access.isManager && r.status !== 'RESOLVED';
  const canWork = access.canWorkOn(r);
  const canStart = canWork && r.status === 'ASSIGNED';
  const canResolve = canWork && r.status === 'IN_PROGRESS';

  const move = (status: 'IN_PROGRESS' | 'RESOLVED'): void => {
    updateStatus.mutate(status, {
      onSuccess: () => {
        setResolveOpen(false);
        toast({
          tone: 'success',
          description: status === 'RESOLVED' ? 'Request marked resolved. The requester has been notified.' : 'Work started.',
        });
      },
      onError: (error) => {
        setResolveOpen(false);
        if (error instanceof ApiError && error.status === 409) onConflict();
        toast({ tone: 'danger', description: describeStatusError(error) });
      },
    });
  };

  const actions =
    canAssign || canStart || canResolve ? (
      <>
        {canAssign && (
          <Button variant="secondary" onClick={() => setAssignOpen(true)}>
            {r.assigneeUserId ? 'Reassign' : 'Assign'}
          </Button>
        )}
        {canStart && (
          <Button onClick={() => move('IN_PROGRESS')} isLoading={updateStatus.isPending}>
            Start work
          </Button>
        )}
        {canResolve && <Button onClick={() => setResolveOpen(true)}>Mark resolved</Button>}
      </>
    ) : undefined;

  return (
    <section aria-labelledby="maintenance-request-heading" className="mx-auto max-w-3xl">
      <PageHeader
        headingId="maintenance-request-heading"
        breadcrumb={breadcrumb}
        title={locationText(r)}
        description={
          <>
            Raised <time dateTime={r.createdAt}>{formatDateTimeIst(r.createdAt)}</time>
          </>
        }
        actions={actions}
      />

      <dl className="mb-6 grid gap-4 rounded-lg border border-[var(--color-border)] bg-[var(--color-surface)] p-4 text-sm sm:grid-cols-2">
        <Detail term="Status">
          <StatusBadge status={r.status} />
        </Detail>
        <Detail term="Location">{locationText(r)}</Detail>
        <Detail term="Raised by">{r.requestedByName ?? 'A society member'}</Detail>
        <Detail term="Assigned to">{r.assigneeName ?? (r.assigneeUserId ? 'A staff member' : 'Not assigned')}</Detail>
        {r.statusUpdatedAt && (
          <Detail term="Status updated">
            <time dateTime={r.statusUpdatedAt}>{formatDateTimeIst(r.statusUpdatedAt)}</time>
          </Detail>
        )}
        {r.resolvedAt && (
          <Detail term="Resolved">
            <time dateTime={r.resolvedAt}>{formatDateTimeIst(r.resolvedAt)}</time>
          </Detail>
        )}
      </dl>

      <h2 className="mb-2 text-base font-semibold text-[var(--color-text-primary)]">Description</h2>
      <p className="whitespace-pre-line break-words text-[var(--color-text-primary)]">{r.description}</p>

      <MaintenanceAttachments request={r} />

      {canAssign && <AssignRequestDialog open={assignOpen} onOpenChange={setAssignOpen} request={r} />}
      <ConfirmDialog
        open={resolveOpen}
        onOpenChange={setResolveOpen}
        title="Mark this request resolved?"
        description="The requester is notified, and a resolved request cannot be reopened or reassigned."
        confirmLabel="Mark resolved"
        tone="primary"
        isPending={updateStatus.isPending}
        onConfirm={() => move('RESOLVED')}
      />
    </section>
  );
}

function Detail({ term, children }: { term: string; children: ReactNode }): JSX.Element {
  return (
    <div>
      <dt className="text-xs font-medium uppercase tracking-wide text-[var(--color-text-secondary)]">{term}</dt>
      <dd className="mt-1 text-[var(--color-text-primary)]">{children}</dd>
    </div>
  );
}
