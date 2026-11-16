import { useEffect } from 'react';
import { Link, useParams } from 'react-router-dom';
import { PageHeader } from '@/components/PageHeader';
import {
  ErrorState,
  SkeletonText,
  Table,
  TableBody,
  TableCell,
  TableHead,
  TableHeaderCell,
  TableRow,
} from '@/components/ui';
import { ApiError, formatDateTimeIst, formatMoney } from '@/lib';
import { useBillingAccess } from './access';
import { INVOICE_STATUS_LABELS, LINE_TYPE_LABELS, isDeduction, periodLabel, useInvoice } from './api';

/** One invoice with its lines. Deductions are named in text, never by sign or colour alone (Req 8.10, 19.1). */
export function InvoiceDetailPage(): JSX.Element {
  const { invoiceId = '' } = useParams();
  const { canViewDues } = useBillingAccess();
  const invoice = useInvoice(invoiceId, canViewDues);
  const inv = invoice.data;

  useEffect(() => {
    document.title = 'Invoice \u00B7 Societix';
  }, []);

  const breadcrumb = (
    <Link to="/billing/invoices" className="font-medium text-[var(--color-accent)] hover:underline">
      Invoicing
    </Link>
  );

  if (!canViewDues) {
    return (
      <section className="mx-auto max-w-4xl">
        <ErrorState title="No access to invoices" description="Ask your society administrator if you need it." />
      </section>
    );
  }
  if (invoice.isLoading) {
    return (
      <section className="mx-auto max-w-4xl">
        <SkeletonText lines={5} label={'Loading invoice\u2026'} />
      </section>
    );
  }
  if (invoice.isError || !inv) {
    const notFound = invoice.error instanceof ApiError && invoice.error.status === 404;
    return (
      <section className="mx-auto max-w-4xl">
        <div className="mb-4 text-sm">{breadcrumb}</div>
        <ErrorState
          title={notFound ? 'Invoice not found' : 'Something went wrong'}
          description={notFound ? 'It may not be visible to you, or it no longer exists.' : 'We could not load this invoice.'}
          {...(notFound ? {} : { onRetry: () => void invoice.refetch() })}
        />
      </section>
    );
  }

  const flat = inv.buildingName ? `${inv.buildingName} \u00B7 Flat ${inv.flatIdentifier}` : `Flat ${inv.flatIdentifier}`;

  return (
    <section aria-labelledby="invoice-heading" className="mx-auto max-w-4xl">
      <PageHeader
        headingId="invoice-heading"
        breadcrumb={breadcrumb}
        title={`Invoice for ${flat}`}
        description={
          <>
            {periodLabel(inv.billingPeriod)}
            {' \u00B7 Raised '}
            <time dateTime={inv.createdAt}>{formatDateTimeIst(inv.createdAt)}</time>
          </>
        }
      />

      <dl className="mb-6 grid gap-4 rounded-lg border border-[var(--color-border)] bg-[var(--color-surface)] p-4 text-sm sm:grid-cols-3">
        <div>
          <dt className="text-xs font-medium uppercase tracking-wide text-[var(--color-text-secondary)]">Status</dt>
          <dd className="mt-1">{INVOICE_STATUS_LABELS[inv.status]}</dd>
        </div>
        <div>
          <dt className="text-xs font-medium uppercase tracking-wide text-[var(--color-text-secondary)]">Billing period</dt>
          <dd className="mt-1">{periodLabel(inv.billingPeriod)}</dd>
        </div>
        <div>
          <dt className="text-xs font-medium uppercase tracking-wide text-[var(--color-text-secondary)]">Total</dt>
          <dd className="mt-1 font-semibold tabular-nums">{formatMoney(inv.total)}</dd>
        </div>
      </dl>

      <Table caption="Invoice lines">
        <TableHead>
          <TableRow>
            <TableHeaderCell>#</TableHeaderCell>
            <TableHeaderCell>Description</TableHeaderCell>
            <TableHeaderCell>Type</TableHeaderCell>
            <TableHeaderCell className="text-right">Amount</TableHeaderCell>
          </TableRow>
        </TableHead>
        <TableBody>
          {[...inv.lines]
            .sort((a, b) => a.lineNo - b.lineNo)
            .map((l) => (
              <TableRow key={l.id}>
                <TableCell className="tabular-nums">{l.lineNo}</TableCell>
                <TableCell className="break-words">{l.description}</TableCell>
                <TableCell>{LINE_TYPE_LABELS[l.lineType]}</TableCell>
                <TableCell className="text-right tabular-nums">
                  {isDeduction(l.lineType) ? `\u2212${formatMoney(l.amount)}` : formatMoney(l.amount)}
                </TableCell>
              </TableRow>
            ))}
        </TableBody>
      </Table>
      <p className="mt-3 text-right text-sm font-semibold tabular-nums">Total: {formatMoney(inv.total)}</p>
    </section>
  );
}
