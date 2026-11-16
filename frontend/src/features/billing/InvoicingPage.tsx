import { useEffect, useState } from 'react';
import { useForm } from 'react-hook-form';
import { Link, useSearchParams } from 'react-router-dom';
import { ConfirmDialog } from '@/components/ConfirmDialog';
import { PageHeader } from '@/components/PageHeader';
import { Pagination } from '@/components/Pagination';
import {
  Alert,
  Button,
  EmptyState,
  ErrorState,
  FormField,
  Input,
  SkeletonText,
  Table,
  TableBody,
  TableCell,
  TableHead,
  TableHeaderCell,
  TableRow,
} from '@/components/ui';
import { ApiError, describeApiError, formatDateTimeIst, formatMoney, zodResolver } from '@/lib';
import { useBillingAccess } from './access';
import {
  INVOICE_STATUS_LABELS,
  currentPeriodIst,
  periodLabel,
  useInvoices,
  useRunInvoices,
  type InvoiceRunResult,
} from './api';
import { runSchema, type RunFormValues } from './schemas';

/** Trigger an invoice run and browse generated invoices (Req 8.5-8.11, 8.12). */
export function InvoicingPage(): JSX.Element {
  const { canRunInvoices, canViewDues } = useBillingAccess();

  useEffect(() => {
    document.title = 'Invoicing \u00B7 Societix';
  }, []);

  if (!canRunInvoices && !canViewDues) {
    return (
      <section className="mx-auto max-w-5xl">
        <ErrorState title="No access to invoicing" description="Ask your society administrator if you need it." />
      </section>
    );
  }

  return (
    <section aria-labelledby="invoicing-heading" className="mx-auto max-w-5xl">
      <PageHeader
        headingId="invoicing-heading"
        title="Invoicing"
        description="Generate invoices for a billing month, and review the invoices raised."
      />
      {canRunInvoices && <RunInvoicesForm />}
      <InvoiceList />
    </section>
  );
}

function RunInvoicesForm(): JSX.Element {
  const run = useRunInvoices();
  const [confirmOpen, setConfirmOpen] = useState(false);
  const [result, setResult] = useState<InvoiceRunResult | null>(null);
  const {
    register,
    handleSubmit,
    getValues,
    formState: { errors },
  } = useForm<RunFormValues>({
    resolver: zodResolver(runSchema),
    defaultValues: { billingPeriod: currentPeriodIst() },
  });

  const confirmRun = (): void => {
    const period = getValues('billingPeriod');
    run.mutate(period, {
      onSuccess: (data) => {
        setConfirmOpen(false);
        setResult(data);
      },
      onError: () => {
        setConfirmOpen(false);
        setResult(null);
      },
    });
  };

  const period = getValues('billingPeriod');
  const notApplicable = result?.outcome === 'NO_APPLICABLE_FLATS';

  return (
    <div className="mb-8 rounded-lg border border-[var(--color-border)] bg-[var(--color-surface)] p-4">
      <h2 className="mb-1 text-base font-semibold text-[var(--color-text-primary)]">Run invoicing</h2>
      <p className="mb-4 text-sm text-[var(--color-text-secondary)]">
        One run per billing month. A run cannot be undone or repeated for the same month.
      </p>
      <form
        onSubmit={handleSubmit(() => setConfirmOpen(true))}
        noValidate
        className="flex flex-wrap items-end gap-3"
      >
        <FormField label="Billing month" error={errors.billingPeriod?.message}>
          <Input type="month" {...register('billingPeriod')} />
        </FormField>
        <Button type="submit" isLoading={run.isPending}>
          Run invoicing
        </Button>
      </form>

      <div aria-live="polite" className="mt-4">
        {run.isError && (
          <Alert tone="danger" title="Invoice run failed">
            {describeRunError(run.error)}
          </Alert>
        )}
        {result && !run.isError && (
          <Alert tone={notApplicable ? 'warning' : 'success'} title={`${periodLabel(result.billingPeriod)}: ${outcomeText(result)}`}>
            {result.outcome === 'GENERATED' ? (
              <p>
                {result.invoiceCount} invoice(s) raised across {result.flatCount} flat(s), totalling{' '}
                {formatMoney(result.totalAmount)}.
              </p>
            ) : (
              <p>No flats had a charge rule in effect for this period.</p>
            )}
            {result.skippedFlats.length > 0 && (
              <p className="mt-1">
                Skipped (no charge rule in effect): {result.skippedFlats.map((f) => f.flatIdentifier).join(', ')}.
              </p>
            )}
          </Alert>
        )}
      </div>

      <ConfirmDialog
        open={confirmOpen}
        onOpenChange={setConfirmOpen}
        title={`Run invoicing for ${periodLabel(period)}?`}
        description="This cannot be undone, and this billing month cannot be run again. Review the month before continuing."
        confirmLabel="Run invoicing"
        tone="primary"
        isPending={run.isPending}
        onConfirm={confirmRun}
      />
    </div>
  );
}

function outcomeText(result: InvoiceRunResult): string {
  return result.outcome === 'GENERATED' ? 'Invoices generated' : 'No applicable flats';
}

/** A user-facing message for a failed run; 409 means the month was already billed. */
function describeRunError(error: unknown): string {
  if (error instanceof ApiError) {
    if (error.status === 409) {
      return error.problem?.detail ?? 'Invoices have already been generated for this billing month.';
    }
    if (error.status === 400) {
      return error.problem?.detail ?? 'One or more flats are missing data this rule type requires (e.g. area).';
    }
  }
  return describeApiError(error);
}

function InvoiceList(): JSX.Element {
  const { canViewDues } = useBillingAccess();
  const [params, setParams] = useSearchParams();
  const period = params.get('period') ?? '';
  const flatId = params.get('flatId') ?? '';
  const [page, setPage] = useState(0);
  const setFilter = (key: 'period' | 'flatId', value: string): void => {
    const next = new URLSearchParams(params);
    if (value) next.set(key, value);
    else next.delete(key);
    setParams(next, { replace: true });
    setPage(0);
  };
  const invoices = useInvoices(period, flatId, page, canViewDues);

  if (!canViewDues) {
    return <></>;
  }

  const data = invoices.data;

  return (
    <div>
      <h2 className="mb-3 text-base font-semibold text-[var(--color-text-primary)]">Invoices</h2>
      <div className="mb-4 flex flex-wrap gap-4">
        <FormField label="Billing month" className="max-w-xs">
          <Input
            type="month"
            value={period}
            onChange={(e) => setFilter('period', e.target.value)}
          />
        </FormField>
        {flatId && (
          <div className="flex items-end gap-2 text-sm text-[var(--color-text-secondary)]">
            <span>Showing invoices for one flat.</span>
            <Button variant="secondary" size="sm" onClick={() => setFilter('flatId', '')}>
              Show all flats
            </Button>
          </div>
        )}
      </div>

      {invoices.isLoading ? (
        <SkeletonText lines={4} label={'Loading invoices\u2026'} />
      ) : invoices.isError ? (
        <ErrorState description="We could not load invoices." onRetry={() => void invoices.refetch()} />
      ) : !data || data.content.length === 0 ? (
        <EmptyState title="No invoices found" description="Try a different month, or run invoicing above." />
      ) : (
        <>
          <Table caption="Invoices">
            <TableHead>
              <TableRow>
                <TableHeaderCell>Flat</TableHeaderCell>
                <TableHeaderCell>Period</TableHeaderCell>
                <TableHeaderCell className="text-right">Total</TableHeaderCell>
                <TableHeaderCell>Status</TableHeaderCell>
                <TableHeaderCell>Raised</TableHeaderCell>
              </TableRow>
            </TableHead>
            <TableBody>
              {data.content.map((inv) => (
                <TableRow key={inv.id}>
                  <TableCell>
                    <Link
                      to={`/billing/invoices/${inv.id}`}
                      className="font-medium text-[var(--color-accent)] hover:underline focus-visible:outline-2 focus-visible:outline-offset-2 focus-visible:outline-[var(--color-focus-ring)]"
                    >
                      {inv.buildingName ? `${inv.buildingName} \u00B7 ${inv.flatIdentifier}` : inv.flatIdentifier}
                    </Link>
                  </TableCell>
                  <TableCell>{periodLabel(inv.billingPeriod)}</TableCell>
                  <TableCell className="text-right tabular-nums">{formatMoney(inv.total)}</TableCell>
                  <TableCell>{INVOICE_STATUS_LABELS[inv.status]}</TableCell>
                  <TableCell>
                    <time dateTime={inv.createdAt}>{formatDateTimeIst(inv.createdAt)}</time>
                  </TableCell>
                </TableRow>
              ))}
            </TableBody>
          </Table>
          <Pagination
            label="Invoice pages"
            page={data.page}
            totalPages={data.totalPages}
            totalElements={data.totalElements}
            onPageChange={setPage}
          />
        </>
      )}
    </div>
  );
}
