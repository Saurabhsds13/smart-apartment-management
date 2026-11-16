import { useEffect } from 'react';
import { Link, useParams } from 'react-router-dom';
import { PageHeader } from '@/components/PageHeader';
import {
  Alert,
  EmptyState,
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
import { usePaymentsAccess } from './access';
import { dateLabel, flatName, methodLabel, periodLabel, useReceipt } from './api';

/**
 * One receipt with its allocations (task 25.7; Req 9.1, 9.5, 19.4). Shows how the amount was
 * split across invoices (allocated) and how much became account credit (unallocated/credited).
 * A clear manual-verification note makes plain this is a hand-entered record, never verified by
 * a bank or gateway (Req 9.4, BR7). Reading requires DUES_VIEW (Req 17.1).
 */
export function ReceiptViewPage(): JSX.Element {
  const { receiptId = '' } = useParams();
  const { canViewDues } = usePaymentsAccess();
  const receipt = useReceipt(receiptId, canViewDues);
  const r = receipt.data;

  useEffect(() => {
    document.title = 'Receipt \u00B7 Societix';
  }, []);

  const breadcrumb = (
    <Link to="/billing/payments" className="font-medium text-[var(--color-accent)] hover:underline">
      Payments
    </Link>
  );

  if (!canViewDues) {
    return (
      <section className="mx-auto max-w-4xl">
        <ErrorState title="No access to receipts" description="Ask your society administrator if you need it." />
      </section>
    );
  }
  if (receipt.isLoading) {
    return (
      <section className="mx-auto max-w-4xl">
        <SkeletonText lines={5} label={'Loading receipt\u2026'} />
      </section>
    );
  }
  if (receipt.isError || !r) {
    const notFound = receipt.error instanceof ApiError && receipt.error.status === 404;
    return (
      <section className="mx-auto max-w-4xl">
        <div className="mb-4 text-sm">{breadcrumb}</div>
        <ErrorState
          title={notFound ? 'Receipt not found' : 'Something went wrong'}
          description={
            notFound ? 'It may not be visible to you, or it no longer exists.' : 'We could not load this receipt.'
          }
          {...(notFound ? {} : { onRetry: () => void receipt.refetch() })}
        />
      </section>
    );
  }

  return (
    <section aria-labelledby="receipt-heading" className="mx-auto max-w-4xl">
      <PageHeader
        headingId="receipt-heading"
        breadcrumb={breadcrumb}
        title={`Receipt ${r.externalReference}`}
        description={
          <>
            {flatName(r.buildingName, r.flatIdentifier)}
            {' \u00B7 Recorded '}
            <time dateTime={r.createdAt}>{formatDateTimeIst(r.createdAt)}</time>
          </>
        }
      />

      <Alert tone="info" title="Manual record">
        This payment was entered by hand by an authorized user. It is not verified by a bank or a payment gateway.
      </Alert>

      <dl className="my-6 grid gap-4 rounded-lg border border-[var(--color-border)] bg-[var(--color-surface)] p-4 text-sm sm:grid-cols-3">
        <Detail term="Amount" value={formatMoney(r.amount)} emphasis />
        <Detail term="Method" value={methodLabel(r.method)} />
        <Detail term="Date received" value={dateLabel(r.receivedOn)} />
        <Detail term="Applied to invoices" value={formatMoney(r.allocatedAmount)} />
        <Detail term="Added to credit" value={formatMoney(r.creditedAmount)} />
        <Detail term="Flat" value={flatName(r.buildingName, r.flatIdentifier)} />
      </dl>

      {r.notes && (
        <p className="mb-6 rounded-md bg-[var(--color-surface-sunken)] px-3 py-2 text-sm text-[var(--color-text-secondary)]">
          <span className="font-medium text-[var(--color-text-primary)]">Notes: </span>
          {r.notes}
        </p>
      )}

      <h2 className="mb-3 text-base font-semibold text-[var(--color-text-primary)]">Allocations</h2>
      {r.allocations.length === 0 ? (
        <EmptyState
          title="Nothing applied to invoices"
          description="The full amount became account credit for the flat, available to allocate later."
        />
      ) : (
        <>
          <Table caption="How this receipt was applied to invoices">
            <TableHead>
              <TableRow>
                <TableHeaderCell>Invoice period</TableHeaderCell>
                <TableHeaderCell className="text-right">Amount applied</TableHeaderCell>
              </TableRow>
            </TableHead>
            <TableBody>
              {r.allocations.map((a) => (
                <TableRow key={a.invoiceId}>
                  <TableCell>
                    <Link
                      to={`/billing/invoices/${a.invoiceId}`}
                      className="font-medium text-[var(--color-accent)] hover:underline focus-visible:outline-2 focus-visible:outline-offset-2 focus-visible:outline-[var(--color-focus-ring)]"
                    >
                      {periodLabel(a.billingPeriod)}
                    </Link>
                  </TableCell>
                  <TableCell className="text-right tabular-nums">{formatMoney(a.amount)}</TableCell>
                </TableRow>
              ))}
            </TableBody>
          </Table>
          <p className="mt-3 text-right text-sm font-semibold tabular-nums">
            Applied: {formatMoney(r.allocatedAmount)}
            {' \u00B7 '}
            Credited: {formatMoney(r.creditedAmount)}
          </p>
        </>
      )}
    </section>
  );
}

function Detail({ term, value, emphasis }: { term: string; value: string; emphasis?: boolean }): JSX.Element {
  return (
    <div>
      <dt className="text-xs font-medium uppercase tracking-wide text-[var(--color-text-secondary)]">{term}</dt>
      <dd className={`mt-1 tabular-nums ${emphasis ? 'text-base font-semibold text-[var(--color-text-primary)]' : ''}`}>
        {value}
      </dd>
    </div>
  );
}
