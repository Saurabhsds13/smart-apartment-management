import { useEffect, useState } from 'react';
import { Link } from 'react-router-dom';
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
import { usePermissions } from '@/hooks';
import {
  type VisitorFilter,
  type VisitorRecord,
  VISITOR_STATUS_LABELS,
  decisionLabel,
  useRecordVisitorExit,
  useVisitorLog,
  visitLocationText,
} from './api';
import { RecordEntryDialog } from './RecordEntryDialog';

const FILTERS: ReadonlyArray<{ value: VisitorFilter; label: string }> = [
  { value: 'ALL', label: 'All' },
  { value: 'INSIDE', label: VISITOR_STATUS_LABELS.INSIDE },
  { value: 'EXITED', label: VISITOR_STATUS_LABELS.EXITED },
];

/** A user-facing message for a failed exit; 409 means the visitor already left (Req 10.6). */
export function describeExitError(error: unknown): string {
  if (error instanceof ApiError && error.status === 409) {
    return error.problem?.detail ?? 'This visitor has already been recorded as exited.';
  }
  return describeApiError(error);
}

/**
 * The visitor log (Req 10.1, 10.6): guards and admins see every visit of the society, newest
 * first, record entries and exits. Buttons are UX only; the server authorizes (Req 17.1).
 */
export function VisitorLogPage(): JSX.Element {
  const { has } = usePermissions();
  const canView = has('VISITOR_LOG_VIEW');
  const canRecord = has('VISITOR_RECORD');
  const [filter, setFilter] = useState<VisitorFilter>('ALL');
  const [page, setPage] = useState(0);
  const [entryOpen, setEntryOpen] = useState(false);
  const [exitTarget, setExitTarget] = useState<VisitorRecord | null>(null);
  const { toast } = useToast();
  const list = useVisitorLog(filter, page, canView);
  const exit = useRecordVisitorExit();
  const data = list.data;

  useEffect(() => {
    document.title = 'Visitors \u00B7 Societix';
  }, []);

  const changeFilter = (next: VisitorFilter): void => {
    setFilter(next);
    setPage(0);
  };

  const confirmExit = (): void => {
    if (!exitTarget) return;
    const name = exitTarget.visitorName;
    exit.mutate(exitTarget.id, {
      onSuccess: () => {
        setExitTarget(null);
        toast({ tone: 'success', description: `Exit recorded for ${name}.` });
      },
      onError: (error) => {
        setExitTarget(null);
        if (error instanceof ApiError && error.status === 409) void list.refetch();
        toast({ tone: 'danger', description: describeExitError(error) });
      },
    });
  };

  const recordButton = canRecord ? <Button onClick={() => setEntryOpen(true)}>Record entry</Button> : undefined;
  const filterLabel = FILTERS.find((f) => f.value === filter)?.label ?? 'All';

  return (
    <section aria-labelledby="visitors-heading" className="mx-auto max-w-5xl">
      <PageHeader
        headingId="visitors-heading"
        title="Visitors"
        description="Visitor entries and exits for your society, newest first."
        actions={recordButton}
      />

      {!canView ? (
        <ErrorState title="No access to the visitor log" description="You can record entries, but the log is not available to you." />
      ) : (
        <>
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
            <SkeletonText lines={5} label={'Loading visitor log\u2026'} />
          ) : list.isError ? (
            <ErrorState description="We could not load the visitor log." onRetry={() => void list.refetch()} />
          ) : !data || data.content.length === 0 ? (
            filter === 'ALL' ? (
              <EmptyState
                title="No visitors yet"
                description={canRecord ? 'Record an entry when a visitor arrives.' : 'Visits will show up here.'}
                action={recordButton}
              />
            ) : (
              <EmptyState title={`No visitors with status "${filterLabel}"`} description="Try another status filter." />
            )
          ) : (
            <>
              <Table caption={filter === 'ALL' ? 'Visitor log' : `${filterLabel} visitors`}>
                <TableHead>
                  <TableRow>
                    <TableHeaderCell>Visitor</TableHeaderCell>
                    <TableHeaderCell>Going to</TableHeaderCell>
                    <TableHeaderCell>Status</TableHeaderCell>
                    <TableHeaderCell>Entered</TableHeaderCell>
                    <TableHeaderCell>Exited</TableHeaderCell>
                    <TableHeaderCell>Decision</TableHeaderCell>
                    <TableHeaderCell>
                      <span className="sr-only">Actions</span>
                    </TableHeaderCell>
                  </TableRow>
                </TableHead>
                <TableBody>
                  {data.content.map((r) => (
                    <TableRow key={r.id}>
                      <TableCell>
                        <Link
                          to={`/visitors/${r.id}`}
                          className="font-medium text-[var(--color-accent)] hover:underline focus-visible:outline-2 focus-visible:outline-offset-2 focus-visible:outline-[var(--color-focus-ring)]"
                        >
                          {r.visitorName}
                        </Link>
                      </TableCell>
                      <TableCell>{visitLocationText(r)}</TableCell>
                      <TableCell>{VISITOR_STATUS_LABELS[r.status]}</TableCell>
                      <TableCell>
                        <time dateTime={r.entryAt}>{formatDateTimeIst(r.entryAt)}</time>
                      </TableCell>
                      <TableCell>
                        {r.exitAt ? <time dateTime={r.exitAt}>{formatDateTimeIst(r.exitAt)}</time> : '\u2014'}
                      </TableCell>
                      <TableCell>{decisionLabel(r.decision)}</TableCell>
                      <TableCell>
                        {canRecord && r.status === 'INSIDE' && (
                          <Button
                            variant="secondary"
                            size="sm"
                            aria-label={`Record exit for ${r.visitorName}`}
                            onClick={() => setExitTarget(r)}
                          >
                            Record exit
                          </Button>
                        )}
                      </TableCell>
                    </TableRow>
                  ))}
                </TableBody>
              </Table>
              <Pagination
                label="Visitor log pages"
                page={data.page}
                totalPages={data.totalPages}
                totalElements={data.totalElements}
                onPageChange={setPage}
              />
            </>
          )}
        </>
      )}

      {canRecord && (
        <RecordEntryDialog
          open={entryOpen}
          onOpenChange={setEntryOpen}
          onRecorded={() => {
            setFilter('ALL');
            setPage(0);
          }}
        />
      )}
      <ConfirmDialog
        open={exitTarget !== null}
        onOpenChange={(open) => {
          if (!open) setExitTarget(null);
        }}
        title="Record this visitor's exit?"
        description={exitTarget ? `${exitTarget.visitorName} will be marked as having left. The time is recorded now.` : ''}
        confirmLabel="Record exit"
        tone="primary"
        isPending={exit.isPending}
        onConfirm={confirmExit}
      />
    </section>
  );
}
