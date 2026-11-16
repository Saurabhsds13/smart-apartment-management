import { useEffect, useState } from 'react';
import { Link, useNavigate } from 'react-router-dom';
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
import { formatMoney } from '@/lib';
import { useBillingAccess } from './access';
import { COMPUTATION_LABELS, dateLabel, useChargeRules } from './api';
import { ChargeRuleFormDialog } from './ChargeRuleFormDialog';

/**
 * Charge rules of the society (Req 8.1). Configuration is for CHARGE_RULE_CONFIGURE holders
 * (UX only; the server authorizes every call, Req 17.1).
 */
export function ChargeRulesPage(): JSX.Element {
  const { canConfigureRules } = useBillingAccess();
  const navigate = useNavigate();
  const [page, setPage] = useState(0);
  const [createOpen, setCreateOpen] = useState(false);
  const rules = useChargeRules(page, canConfigureRules);

  useEffect(() => {
    document.title = 'Charge rules \u00B7 Societix';
  }, []);

  if (!canConfigureRules) {
    return (
      <section className="mx-auto max-w-5xl">
        <ErrorState title="No access to charge rules" description="Ask your society administrator if you need it." />
      </section>
    );
  }

  const data = rules.data;
  const createButton = <Button onClick={() => setCreateOpen(true)}>Create charge rule</Button>;

  return (
    <section aria-labelledby="charge-rules-heading" className="mx-auto max-w-5xl">
      <PageHeader
        headingId="charge-rules-heading"
        title="Charge rules"
        description="What each flat is billed. Changes are saved as new dated versions; history is kept."
        actions={createButton}
      />

      {rules.isLoading ? (
        <SkeletonText lines={5} label={'Loading charge rules\u2026'} />
      ) : rules.isError ? (
        <ErrorState description="We could not load charge rules." onRetry={() => void rules.refetch()} />
      ) : !data || data.content.length === 0 ? (
        <EmptyState
          title="No charge rules yet"
          description="Create a rule, such as monthly maintenance, before generating invoices."
          action={createButton}
        />
      ) : (
        <>
          <Table caption="Charge rules in your society">
            <TableHead>
              <TableRow>
                <TableHeaderCell>Rule</TableHeaderCell>
                <TableHeaderCell>Status</TableHeaderCell>
                <TableHeaderCell>Current type</TableHeaderCell>
                <TableHeaderCell className="text-right">Current amount</TableHeaderCell>
                <TableHeaderCell>Effective from</TableHeaderCell>
                <TableHeaderCell className="text-right">Versions</TableHeaderCell>
              </TableRow>
            </TableHead>
            <TableBody>
              {data.content.map((r) => (
                <TableRow key={r.id}>
                  <TableCell>
                    <Link
                      to={`/billing/charge-rules/${r.id}`}
                      className="font-medium text-[var(--color-accent)] hover:underline focus-visible:outline-2 focus-visible:outline-offset-2 focus-visible:outline-[var(--color-focus-ring)]"
                    >
                      {r.name}
                    </Link>
                  </TableCell>
                  <TableCell>{r.active ? 'Active' : 'Inactive'}</TableCell>
                  <TableCell>{r.currentVersion ? COMPUTATION_LABELS[r.currentVersion.computationType] : 'Not yet in effect'}</TableCell>
                  <TableCell className="text-right tabular-nums">
                    {r.currentVersion ? formatMoney(r.currentVersion.amount) : '\u2014'}
                  </TableCell>
                  <TableCell>{r.currentVersion ? dateLabel(r.currentVersion.effectiveFrom) : '\u2014'}</TableCell>
                  <TableCell className="text-right tabular-nums">{r.versions.length}</TableCell>
                </TableRow>
              ))}
            </TableBody>
          </Table>
          <Pagination
            label="Charge rule pages"
            page={data.page}
            totalPages={data.totalPages}
            totalElements={data.totalElements}
            onPageChange={setPage}
          />
        </>
      )}

      <ChargeRuleFormDialog
        open={createOpen}
        onOpenChange={setCreateOpen}
        onCreated={(rule) => navigate(`/billing/charge-rules/${rule.id}`)}
      />
    </section>
  );
}
