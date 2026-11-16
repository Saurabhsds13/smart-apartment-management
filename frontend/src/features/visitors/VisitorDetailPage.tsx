import { useEffect, useState, type ReactNode } from 'react';
import { Link, useParams } from 'react-router-dom';
import { PageHeader } from '@/components/PageHeader';
import { Alert, Button, ErrorState, SkeletonText, useToast } from '@/components/ui';
import { usePermissions } from '@/hooks';
import { ApiError, describeApiError, formatDateTimeIst } from '@/lib';
import {
  type VisitDecision,
  type VisitorRecord,
  VISITOR_STATUS_LABELS,
  decisionLabel,
  useDecideVisit,
  useVisitor,
  visitLocationText,
} from './api';

/** A user-facing message for a failed decision (Req 11.2): 403 not your flat, 409 already settled. */
export function describeDecisionError(error: unknown): string {
  if (error instanceof ApiError && error.status === 403) {
    return 'You can only approve or deny visits to a flat you are associated with.';
  }
  if (error instanceof ApiError && error.status === 409) {
    return `${error.problem?.detail ?? 'This visit has already been decided or the visitor has left.'} The visit has been reloaded.`;
  }
  return describeApiError(error);
}

/**
 * One visitor record. Residents land here from the VISITOR_ARRIVED notification and approve
 * or deny the visit once, while the visitor is inside (Req 11.2). Out-of-scope ids are a 404.
 */
export function VisitorDetailPage(): JSX.Element {
  const { visitorId = '' } = useParams();
  const visitor = useVisitor(visitorId);
  const r = visitor.data;

  useEffect(() => {
    document.title = 'Visitor \u00B7 Societix';
  }, []);

  if (visitor.isLoading) {
    return (
      <section className="mx-auto max-w-3xl">
        <SkeletonText lines={5} label={'Loading visitor\u2026'} />
      </section>
    );
  }
  if (visitor.isError || !r) {
    const notFound = visitor.error instanceof ApiError && visitor.error.status === 404;
    return (
      <section className="mx-auto max-w-3xl">
        <ErrorState
          title={notFound ? 'Visitor not found' : 'Something went wrong'}
          description={notFound ? 'It may not be visible to you, or it no longer exists.' : 'We could not load this visitor.'}
          {...(notFound ? {} : { onRetry: () => void visitor.refetch() })}
        />
      </section>
    );
  }
  return <VisitorDetail visitor={r} onConflict={() => void visitor.refetch()} />;
}

function VisitorDetail({ visitor: r, onConflict }: { visitor: VisitorRecord; onConflict: () => void }): JSX.Element {
  const { toast } = useToast();
  const { has } = usePermissions();
  const decide = useDecideVisit(r.id);
  const [error, setError] = useState<string | null>(null);

  const canDecide = has('VISIT_DECIDE') && r.decision === null && r.status === 'INSIDE';

  const submit = (decision: VisitDecision): void => {
    setError(null);
    decide.mutate(decision, {
      onSuccess: () =>
        toast({
          tone: 'success',
          description: decision === 'APPROVED' ? 'Visit approved. The guard has been notified.' : 'Visit denied. The guard has been notified.',
        }),
      onError: (e) => {
        if (e instanceof ApiError && e.status === 409) onConflict();
        setError(describeDecisionError(e));
      },
    });
  };

  const breadcrumb = has('VISITOR_LOG_VIEW') ? (
    <Link to="/visitors" className="font-medium text-[var(--color-accent)] hover:underline">
      Visitors
    </Link>
  ) : undefined;

  return (
    <section aria-labelledby="visitor-heading" className="mx-auto max-w-3xl">
      <PageHeader
        headingId="visitor-heading"
        breadcrumb={breadcrumb}
        title={r.visitorName}
        description={
          <>
            Arrived <time dateTime={r.entryAt}>{formatDateTimeIst(r.entryAt)}</time>
          </>
        }
        actions={
          canDecide ? (
            <>
              <Button onClick={() => submit('APPROVED')} isLoading={decide.isPending && decide.variables === 'APPROVED'} disabled={decide.isPending}>
                Approve
              </Button>
              <Button variant="danger" onClick={() => submit('DENIED')} isLoading={decide.isPending && decide.variables === 'DENIED'} disabled={decide.isPending}>
                Deny
              </Button>
            </>
          ) : undefined
        }
      />

      {error && (
        <Alert tone="danger" className="mb-4">
          {error}
        </Alert>
      )}

      <dl className="grid gap-4 rounded-lg border border-[var(--color-border)] bg-[var(--color-surface)] p-4 text-sm sm:grid-cols-2">
        <Detail term="Status">{VISITOR_STATUS_LABELS[r.status]}</Detail>
        <Detail term="Decision">{decisionLabel(r.decision)}</Detail>
        <Detail term="Going to">{visitLocationText(r)}</Detail>
        <Detail term="Contact">{r.contact || 'Not given'}</Detail>
        <Detail term="Entered">
          <time dateTime={r.entryAt}>{formatDateTimeIst(r.entryAt)}</time>
        </Detail>
        <Detail term="Exited">{r.exitAt ? <time dateTime={r.exitAt}>{formatDateTimeIst(r.exitAt)}</time> : 'Still inside'}</Detail>
        {r.decisionAt && (
          <Detail term="Decided">
            <time dateTime={r.decisionAt}>{formatDateTimeIst(r.decisionAt)}</time>
          </Detail>
        )}
      </dl>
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
