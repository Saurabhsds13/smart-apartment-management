import { useEffect, useState } from 'react';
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
} from '@/components/ui';
import { formatDateTimeIst, formatMoney } from '@/lib';
import { usePaymentsAccess } from './access';
import { flatName, useCredits, type Credit } from './api';
import { AllocateCreditDialog } from './AllocateCreditDialog';

/**
 * Flats' unallocated account-credit balances (task 25.7; Req 9.5, 9.6). Reading needs DUES_VIEW;
 * allocating needs PAYMENT_ADJUST (UX only; the server authorizes every call, Req 17.1).
 */
export function CreditsPage(): JSX.Element {
  const { canViewDues, canAdjust } = usePaymentsAccess();
  const [page, setPage] = useState(0);
  const [selected, setSelected] = useState<Credit | null>(null);
  const credits = useCredits('', page, canViewDues);

  useEffect(() => {
    document.title = 'Account credit \u00B7 Societix';
  }, []);

  if (!canViewDues) {
    return (
      <section className="mx-auto max-w-5xl">
        <ErrorState title="No access to account credit" description="Ask your society administrator if you need it." />
      </section>
    );
  }

  const data = credits.data;

  return (
    <section aria-labelledby="credits-heading" className="mx-auto max-w-5xl">
      <PageHeader
        headingId="credits-heading"
        title="Account credit"
        description="Money paid beyond what was owed, held per flat. Allocate it to open invoices when you are ready."
      />

      {credits.isLoading ? (
        <SkeletonText lines={5} label={'Loading account credit\u2026'} />
      ) : credits.isError ? (
        <ErrorState description="We could not load account credit." onRetry={() => void credits.refetch()} />
      ) : !data || data.content.length === 0 ? (
        <EmptyState
          title="No account credit"
          description="Credit appears when a flat pays more than it owes."
        />
      ) : (
        <>
          <Table caption="Account credit by flat">
            <TableHead>
              <TableRow>
                <TableHeaderCell>Flat</TableHeaderCell>
                <TableHeaderCell className="text-right">Balance</TableHeaderCell>
                <TableHeaderCell>Updated</TableHeaderCell>
                {canAdjust && <TableHeaderCell><span className="sr-only">Actions</span></TableHeaderCell>}
              </TableRow>
            </TableHead>
            <TableBody>
              {data.content.map((c) => (
                <TableRow key={c.flatId}>
                  <TableCell>{flatName(c.buildingName, c.flatIdentifier)}</TableCell>
                  <TableCell className="text-right tabular-nums">{formatMoney(c.balance)}</TableCell>
                  <TableCell>
                    <time dateTime={c.updatedAt}>{formatDateTimeIst(c.updatedAt)}</time>
                  </TableCell>
                  {canAdjust && (
                    <TableCell className="text-right">
                      <Button
                        variant="secondary"
                        size="sm"
                        onClick={() => setSelected(c)}
                        disabled={(Number(c.balance) || 0) <= 0}
                      >
                        Allocate credit
                      </Button>
                    </TableCell>
                  )}
                </TableRow>
              ))}
            </TableBody>
          </Table>
          <Pagination
            label="Account credit pages"
            page={data.page}
            totalPages={data.totalPages}
            totalElements={data.totalElements}
            onPageChange={setPage}
          />
        </>
      )}

      {selected && (
        <AllocateCreditDialog
          open={selected !== null}
          onOpenChange={(open) => {
            if (!open) setSelected(null);
          }}
          credit={selected}
        />
      )}
    </section>
  );
}
