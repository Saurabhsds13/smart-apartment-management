import { useEffect, useState } from 'react';
import { Link } from 'react-router-dom';
import { PageHeader } from '@/components/PageHeader';
import { Pagination } from '@/components/Pagination';
import {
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
import { formatMoney } from '@/lib';
import { usePaymentsAccess } from './access';
import { dateLabel, flatName, methodLabel, useReceipts } from './api';
import { RecordPaymentDialog } from './RecordPaymentDialog';

/**
 * Recorded payments of the society (task 25.7; Req 9.1). Recording is for PAYMENT_RECORD holders;
 * reading the list needs DUES_VIEW. Hiding a control is a UX affordance only (Req 17.1); the
 * server authorizes every call.
 */
export function PaymentsPage(): JSX.Element {
  const { canView, canRecord, canViewDues } = usePaymentsAccess();
  const [from, setFrom] = useState('');
  const [to, setTo] = useState('');
  const [page, setPage] = useState(0);
  const [recordOpen, setRecordOpen] = useState(false);
  const receipts = useReceipts('', from, to, page, canViewDues);

  useEffect(() => {
    document.title = 'Payments \u00B7 Societix';
  }, []);

  if (!canView) {
    return (
      <section className="mx-auto max-w-5xl">
        <ErrorState title="No access to payments" description="Ask your society administrator if you need it." />
      </section>
    );
  }

  const recordButton = canRecord ? (
    <Button onClick={() => setRecordOpen(true)}>Record payment</Button>
  ) : undefined;
  const data = receipts.data;

  return (
    <section aria-labelledby="payments-heading" className="mx-auto max-w-5xl">
      <PageHeader
        headingId="payments-heading"
        title="Payments"
        description="Payments recorded by hand for your society. Each entry is a receipt; none is verified by a bank or gateway."
        actions={recordButton}
      />

      {canViewDues ? (
        <>
          <div className="mb-4 flex flex-wrap gap-4">
            <FormField label="From (received)" className="max-w-xs">
              <Input
                type="date"
                value={from}
                onChange={(e) => {
                  setFrom(e.target.value);
                  setPage(0);
                }}
              />
            </FormField>
            <FormField label="To (received)" className="max-w-xs">
              <Input
                type="date"
                value={to}
                onChange={(e) => {
                  setTo(e.target.value);
                  setPage(0);
                }}
              />
            </FormField>
          </div>

          {receipts.isLoading ? (
            <SkeletonText lines={5} label={'Loading payments\u2026'} />
          ) : receipts.isError ? (
            <ErrorState description="We could not load payments." onRetry={() => void receipts.refetch()} />
          ) : !data || data.content.length === 0 ? (
            <EmptyState
              title="No payments found"
              description={
                from || to ? 'Try a wider date range.' : 'Record a payment to see it here.'
              }
              {...(recordButton ? { action: recordButton } : {})}
            />
          ) : (
            <>
              <Table caption="Recorded payments">
                <TableHead>
                  <TableRow>
                    <TableHeaderCell>Reference</TableHeaderCell>
                    <TableHeaderCell>Flat</TableHeaderCell>
                    <TableHeaderCell className="text-right">Amount</TableHeaderCell>
                    <TableHeaderCell>Method</TableHeaderCell>
                    <TableHeaderCell>Received</TableHeaderCell>
                  </TableRow>
                </TableHead>
                <TableBody>
                  {data.content.map((r) => (
                    <TableRow key={r.id}>
                      <TableCell>
                        <Link
                          to={`/billing/payments/${r.id}`}
                          className="font-medium text-[var(--color-accent)] hover:underline focus-visible:outline-2 focus-visible:outline-offset-2 focus-visible:outline-[var(--color-focus-ring)]"
                        >
                          {r.externalReference}
                        </Link>
                      </TableCell>
                      <TableCell>{flatName(r.buildingName, r.flatIdentifier)}</TableCell>
                      <TableCell className="text-right tabular-nums">{formatMoney(r.amount)}</TableCell>
                      <TableCell>{methodLabel(r.method)}</TableCell>
                      <TableCell>{dateLabel(r.receivedOn)}</TableCell>
                    </TableRow>
                  ))}
                </TableBody>
              </Table>
              <Pagination
                label="Payment pages"
                page={data.page}
                totalPages={data.totalPages}
                totalElements={data.totalElements}
                onPageChange={setPage}
              />
            </>
          )}
        </>
      ) : (
        <p className="rounded-lg border border-dashed border-[var(--color-border-strong)] bg-[var(--color-surface)] px-5 py-4 text-sm text-[var(--color-text-secondary)]">
          You can record payments here. Ask for dues access to also browse the receipt history.
        </p>
      )}

      <RecordPaymentDialog open={recordOpen} onOpenChange={setRecordOpen} />
    </section>
  );
}
