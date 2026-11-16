import { useEffect, useState } from 'react';
import { Link } from 'react-router-dom';
import { PageHeader } from '@/components/PageHeader';
import { Pagination } from '@/components/Pagination';
import {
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
import { useBillingAccess } from './access';
import { COLLECTION_STATE_LABELS, periodLabel, useCollectionStatus } from './api';

/** Per-flat invoiced / paid / outstanding for a period (Req 8.12). Status is always text (Req 19.1). */
export function CollectionStatusPage(): JSX.Element {
  const { canViewDues } = useBillingAccess();
  const [period, setPeriod] = useState('');
  const [search, setSearch] = useState('');
  const [q, setQ] = useState('');
  const [page, setPage] = useState(0);
  const status = useCollectionStatus(period, q, page, canViewDues);

  useEffect(() => {
    document.title = 'Collection status \u00B7 Societix';
  }, []);

  // Debounce the search box so typing does not fire a request per keystroke.
  useEffect(() => {
    const t = setTimeout(() => {
      setQ(search.trim());
      setPage(0);
    }, 300);
    return () => clearTimeout(t);
  }, [search]);

  if (!canViewDues) {
    return (
      <section className="mx-auto max-w-5xl">
        <ErrorState title="No access to collection status" description="Ask your society administrator if you need it." />
      </section>
    );
  }

  const data = status.data;

  return (
    <section aria-labelledby="collection-heading" className="mx-auto max-w-5xl">
      <PageHeader
        headingId="collection-heading"
        title="Collection status"
        description="How much each flat has been invoiced, has paid, and still owes."
      />

      <div className="mb-4 flex flex-wrap gap-4">
        <FormField label="Billing month" description="Leave empty for all periods." className="max-w-xs">
          <Input
            type="month"
            value={period}
            onChange={(e) => {
              setPeriod(e.target.value);
              setPage(0);
            }}
          />
        </FormField>
        <FormField label="Search flats" className="max-w-xs">
          <Input type="search" value={search} onChange={(e) => setSearch(e.target.value)} placeholder="Flat or building" />
        </FormField>
      </div>

      {status.isLoading ? (
        <SkeletonText lines={5} label={'Loading collection status\u2026'} />
      ) : status.isError ? (
        <ErrorState description="We could not load collection status." onRetry={() => void status.refetch()} />
      ) : !data ? null : (
        <>
          <dl
            aria-label={`Totals for ${periodLabel(data.billingPeriod)}`}
            className="mb-4 grid gap-3 rounded-lg border border-[var(--color-border)] bg-[var(--color-surface)] p-4 text-sm sm:grid-cols-4"
          >
            <Total term="Period" value={periodLabel(data.billingPeriod)} />
            <Total term="Total invoiced" value={formatMoney(data.totalInvoiced)} />
            <Total term="Total paid" value={formatMoney(data.totalPaid)} />
            <Total term="Total outstanding" value={formatMoney(data.totalOutstanding)} />
          </dl>

          {data.flats.content.length === 0 ? (
            <EmptyState
              title={q ? 'No flats match your search' : 'No flats to show'}
              description={q ? `Nothing found for "${q}".` : 'Add flats, then run invoicing.'}
            />
          ) : (
            <>
              <Table caption={`Collection status by flat, ${periodLabel(data.billingPeriod)}`}>
                <TableHead>
                  <TableRow>
                    <TableHeaderCell>Flat</TableHeaderCell>
                    <TableHeaderCell>Status</TableHeaderCell>
                    <TableHeaderCell className="text-right">Invoiced</TableHeaderCell>
                    <TableHeaderCell className="text-right">Paid</TableHeaderCell>
                    <TableHeaderCell className="text-right">Outstanding</TableHeaderCell>
                    <TableHeaderCell className="text-right">Invoices</TableHeaderCell>
                  </TableRow>
                </TableHead>
                <TableBody>
                  {data.flats.content.map((f) => (
                    <TableRow key={f.flatId}>
                      <TableCell>
                        {f.invoiceCount > 0 ? (
                          <Link
                            to={`/billing/invoices?flatId=${encodeURIComponent(f.flatId)}${period ? `&period=${encodeURIComponent(period)}` : ''}`}
                            className="font-medium text-[var(--color-accent)] hover:underline focus-visible:outline-2 focus-visible:outline-offset-2 focus-visible:outline-[var(--color-focus-ring)]"
                          >
                            {flatName(f.buildingName, f.flatIdentifier)}
                          </Link>
                        ) : (
                          flatName(f.buildingName, f.flatIdentifier)
                        )}
                      </TableCell>
                      <TableCell>{COLLECTION_STATE_LABELS[f.status]}</TableCell>
                      <TableCell className="text-right tabular-nums">{formatMoney(f.invoiced)}</TableCell>
                      <TableCell className="text-right tabular-nums">{formatMoney(f.paid)}</TableCell>
                      <TableCell className="text-right tabular-nums">{formatMoney(f.outstanding)}</TableCell>
                      <TableCell className="text-right tabular-nums">{f.invoiceCount}</TableCell>
                    </TableRow>
                  ))}
                </TableBody>
              </Table>
              <Pagination
                label="Collection status pages"
                page={data.flats.page}
                totalPages={data.flats.totalPages}
                totalElements={data.flats.totalElements}
                onPageChange={setPage}
              />
            </>
          )}
        </>
      )}
    </section>
  );
}

function flatName(building: string | null, identifier: string): string {
  return building ? `${building} \u00B7 ${identifier}` : identifier;
}

function Total({ term, value }: { term: string; value: string }): JSX.Element {
  return (
    <div>
      <dt className="text-xs font-medium uppercase tracking-wide text-[var(--color-text-secondary)]">{term}</dt>
      <dd className="mt-1 text-base font-semibold tabular-nums text-[var(--color-text-primary)]">{value}</dd>
    </div>
  );
}
