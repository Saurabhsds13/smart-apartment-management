import { useEffect, useState } from 'react';
import {
  Alert,
  Button,
  Dialog,
  DialogContent,
  DialogFooter,
  Table,
  TableBody,
  TableCell,
  TableHead,
  TableHeaderCell,
  TableRow,
  useToast,
} from '@/components/ui';
import { describeApiError, formatMoney } from '@/lib';
import {
  flatName,
  periodLabel,
  useAllocateCredit,
  type Credit,
  type CreditAllocationResult,
} from './api';

/**
 * Allocate a flat's unallocated account credit to its open invoices, oldest first (task 25.7;
 * Req 9.6). Invoice selection is left to the server (all open invoices) for the simplest flow;
 * the server stays authoritative and answers 409 when there is nothing to allocate. Requires
 * PAYMENT_ADJUST (Req 17.1). On success the per-invoice result and remaining balance are shown.
 */
export function AllocateCreditDialog({
  open,
  onOpenChange,
  credit,
}: {
  open: boolean;
  onOpenChange: (open: boolean) => void;
  credit: Credit;
}): JSX.Element {
  const { toast } = useToast();
  const allocate = useAllocateCredit();
  const [result, setResult] = useState<CreditAllocationResult | null>(null);

  useEffect(() => {
    if (open) {
      allocate.reset();
      setResult(null);
    }
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [open]);

  const onAllocate = (): void => {
    allocate.mutate(
      { flatId: credit.flatId },
      {
        onSuccess: (data) => {
          setResult(data);
          toast({
            tone: 'success',
            description: `Allocated ${formatMoney(data.allocatedAmount)} from credit. ${formatMoney(data.remainingBalance)} left.`,
          });
        },
      },
    );
  };

  return (
    <Dialog open={open} onOpenChange={onOpenChange}>
      <DialogContent
        title="Allocate account credit"
        description={`Apply ${flatName(credit.buildingName, credit.flatIdentifier)}'s credit to its open invoices, oldest first.`}
        className="max-h-[calc(100vh-2rem)] w-[min(36rem,calc(100vw-2rem))] overflow-y-auto"
      >
        <div className="flex flex-col gap-4">
          {allocate.isError && <Alert tone="danger">{describeApiError(allocate.error)}</Alert>}

          {result ? (
            <>
              <Alert tone="success" title="Credit allocated">
                {formatMoney(result.allocatedAmount)} applied. Remaining balance: {formatMoney(result.remainingBalance)}.
              </Alert>
              {result.allocations.length > 0 && (
                <Table caption="Credit applied to invoices">
                  <TableHead>
                    <TableRow>
                      <TableHeaderCell>Invoice period</TableHeaderCell>
                      <TableHeaderCell className="text-right">Amount applied</TableHeaderCell>
                    </TableRow>
                  </TableHead>
                  <TableBody>
                    {result.allocations.map((a) => (
                      <TableRow key={a.invoiceId}>
                        <TableCell>{periodLabel(a.billingPeriod)}</TableCell>
                        <TableCell className="text-right tabular-nums">{formatMoney(a.amount)}</TableCell>
                      </TableRow>
                    ))}
                  </TableBody>
                </Table>
              )}
              <DialogFooter>
                <Button onClick={() => onOpenChange(false)}>Done</Button>
              </DialogFooter>
            </>
          ) : (
            <>
              <dl className="grid gap-3 rounded-lg border border-[var(--color-border)] bg-[var(--color-surface)] p-4 text-sm sm:grid-cols-2">
                <div>
                  <dt className="text-xs font-medium uppercase tracking-wide text-[var(--color-text-secondary)]">Flat</dt>
                  <dd className="mt-1">{flatName(credit.buildingName, credit.flatIdentifier)}</dd>
                </div>
                <div>
                  <dt className="text-xs font-medium uppercase tracking-wide text-[var(--color-text-secondary)]">
                    Available credit
                  </dt>
                  <dd className="mt-1 text-base font-semibold tabular-nums">{formatMoney(credit.balance)}</dd>
                </div>
              </dl>
              <p className="text-sm text-[var(--color-text-secondary)]">
                The credit is applied to the flat's oldest open invoices first. Anything left stays as credit.
              </p>
              <DialogFooter>
                <Button variant="secondary" onClick={() => onOpenChange(false)} disabled={allocate.isPending}>
                  Cancel
                </Button>
                <Button onClick={onAllocate} isLoading={allocate.isPending}>
                  Allocate credit
                </Button>
              </DialogFooter>
            </>
          )}
        </div>
      </DialogContent>
    </Dialog>
  );
}
