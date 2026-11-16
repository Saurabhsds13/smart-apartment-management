import { useEffect, useMemo, useState } from 'react';
import { PageHeader } from '@/components/PageHeader';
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
import { BOOKING_STATUS_LABELS, type BookingStatus } from '@/features/facilities/api';
import { STATUS_LABELS as MAINTENANCE_STATUS_LABELS, type MaintenanceStatus } from '@/features/maintenance/api';
import { useReportAccess } from './access';
import {
  type FinancialReport,
  type OperationalReport,
  financialCsvHref,
  operationalCsvHref,
  useFinancialReport,
  useOperationalReport,
} from './api';

/** Every maintenance status, so a zero-state still lists each bucket (Req 14.5). */
const MAINTENANCE_ORDER: ReadonlyArray<MaintenanceStatus> = ['OPEN', 'ASSIGNED', 'IN_PROGRESS', 'RESOLVED'];
/** Every booking status, in a stable reading order. */
const BOOKING_ORDER: ReadonlyArray<BookingStatus> = ['PENDING', 'CONFIRMED', 'REJECTED', 'CANCELLED', 'NO_SHOW'];

/**
 * Tenant-scoped reports for the current society (task 31.4; Req 14.1-14.6). A financial/collection
 * report by billing period and an operational report over an IST date range. Figures are text
 * (status never relies on colour, Req 19.1) and amounts use Indian grouping. Empty data is shown as
 * a clear zero-state, never an error (Req 14.5). The whole page is gated on REPORT_GENERATE; the
 * server still authorizes every call (Req 17.1). Each report offers a CSV download.
 */
export function ReportsPage(): JSX.Element {
  const { canView } = useReportAccess();

  useEffect(() => {
    document.title = 'Reports \u00B7 Societix';
  }, []);

  if (!canView) {
    return (
      <section className="mx-auto max-w-5xl">
        <ErrorState
          title="No access to reports"
          description="You need the report permission. Ask your society administrator if you need it."
        />
      </section>
    );
  }

  return (
    <section aria-labelledby="reports-heading" className="mx-auto max-w-5xl">
      <PageHeader
        headingId="reports-heading"
        title="Reports"
        description="Financial collection and operational activity for your society."
      />
      <div className="flex flex-col gap-10">
        <FinancialSection />
        <OperationalSection />
      </div>
    </section>
  );
}

function FinancialSection(): JSX.Element {
  const [period, setPeriod] = useState('');
  const query = useFinancialReport(period);
  const data = query.data;

  return (
    <section aria-labelledby="financial-heading" className="flex flex-col gap-4">
      <div className="flex flex-wrap items-end justify-between gap-4">
        <div>
          <h2 id="financial-heading" className="text-lg font-semibold text-[var(--color-text-primary)]">
            Financial report
          </h2>
          <p className="mt-1 text-sm text-[var(--color-text-secondary)]">
            What each flat has been invoiced, has paid, and still owes.
          </p>
        </div>
        <a
          href={financialCsvHref(period)}
          download
          className="inline-flex items-center rounded-md border border-[var(--color-border-strong)] bg-[var(--color-surface)] px-3 py-2 text-sm font-medium text-[var(--color-text-primary)] hover:border-[var(--color-accent)] focus-visible:outline-2 focus-visible:outline-offset-2 focus-visible:outline-[var(--color-focus-ring)]"
        >
          Download CSV
        </a>
      </div>

      <FormField label="Billing month" description="Leave empty for all periods." className="max-w-xs">
        <Input type="month" value={period} onChange={(e) => setPeriod(e.target.value)} />
      </FormField>

      {query.isLoading ? (
        <SkeletonText lines={5} label={'Loading financial report\u2026'} />
      ) : query.isError ? (
        <ErrorState description="We could not load the financial report." onRetry={() => void query.refetch()} />
      ) : data ? (
        <FinancialBody report={data} period={period} />
      ) : null}
    </section>
  );
}

function FinancialBody({ report, period }: { report: FinancialReport; period: string }): JSX.Element {
  const label = periodLabel(period);
  return (
    <>
      <dl
        aria-label={`Society totals for ${label}`}
        className="grid gap-3 rounded-lg border border-[var(--color-border)] bg-[var(--color-surface)] p-4 text-sm sm:grid-cols-4"
      >
        <Figure term="Period" value={label} />
        <Figure term="Total invoiced" value={formatMoney(report.totalInvoiced)} />
        <Figure term="Total paid" value={formatMoney(report.totalPaid)} />
        <Figure term="Total outstanding" value={formatMoney(report.totalOutstanding)} />
      </dl>

      {report.rows.length === 0 ? (
        <EmptyState
          title={`No data for ${label}`}
          description="No flats have figures for this period yet. Add flats and run invoicing to see collection here."
        />
      ) : (
        <Table caption={`Financial report by flat, ${label}`}>
          <TableHead>
            <TableRow>
              <TableHeaderCell>Flat</TableHeaderCell>
              <TableHeaderCell>Building</TableHeaderCell>
              <TableHeaderCell className="text-right">Invoiced</TableHeaderCell>
              <TableHeaderCell className="text-right">Paid</TableHeaderCell>
              <TableHeaderCell className="text-right">Outstanding</TableHeaderCell>
            </TableRow>
          </TableHead>
          <TableBody>
            {report.rows.map((row) => (
              <TableRow key={row.flatId}>
                <TableCell>{row.flatIdentifier}</TableCell>
                <TableCell>{row.buildingName}</TableCell>
                <TableCell className="text-right tabular-nums">{formatMoney(row.invoiced)}</TableCell>
                <TableCell className="text-right tabular-nums">{formatMoney(row.paid)}</TableCell>
                <TableCell className="text-right tabular-nums">{formatMoney(row.outstanding)}</TableCell>
              </TableRow>
            ))}
          </TableBody>
        </Table>
      )}
    </>
  );
}

function OperationalSection(): JSX.Element {
  const defaults = useMemo(defaultRange, []);
  const [from, setFrom] = useState(defaults.from);
  const [to, setTo] = useState(defaults.to);
  const ready = Boolean(from) && Boolean(to);
  const query = useOperationalReport(from, to, ready);
  const data = query.data;

  return (
    <section aria-labelledby="operational-heading" className="flex flex-col gap-4">
      <div className="flex flex-wrap items-end justify-between gap-4">
        <div>
          <h2 id="operational-heading" className="text-lg font-semibold text-[var(--color-text-primary)]">
            Operational report
          </h2>
          <p className="mt-1 text-sm text-[var(--color-text-secondary)]">
            Maintenance, visitor, and booking activity over a date range (IST).
          </p>
        </div>
        <a
          href={operationalCsvHref(from, to)}
          download
          aria-disabled={ready ? undefined : true}
          className="inline-flex items-center rounded-md border border-[var(--color-border-strong)] bg-[var(--color-surface)] px-3 py-2 text-sm font-medium text-[var(--color-text-primary)] hover:border-[var(--color-accent)] focus-visible:outline-2 focus-visible:outline-offset-2 focus-visible:outline-[var(--color-focus-ring)]"
        >
          Download CSV
        </a>
      </div>

      <div className="flex flex-wrap gap-4">
        <FormField label="From (IST)" className="max-w-xs">
          <Input type="date" value={from} max={to || undefined} onChange={(e) => setFrom(e.target.value)} />
        </FormField>
        <FormField label="To (IST)" className="max-w-xs">
          <Input type="date" value={to} min={from || undefined} onChange={(e) => setTo(e.target.value)} />
        </FormField>
      </div>

      {!ready ? (
        <EmptyState title="Pick a date range" description="Choose a from and to date to see operational activity." />
      ) : query.isLoading ? (
        <SkeletonText lines={5} label={'Loading operational report\u2026'} />
      ) : query.isError ? (
        <ErrorState description="We could not load the operational report." onRetry={() => void query.refetch()} />
      ) : data ? (
        <OperationalBody report={data} from={from} to={to} />
      ) : null}
    </section>
  );
}

function OperationalBody({ report, from, to }: { report: OperationalReport; from: string; to: string }): JSX.Element {
  const maintenanceTotal = MAINTENANCE_ORDER.reduce((sum, s) => sum + (report.maintenanceByStatus[s] ?? 0), 0);
  const bookingTotal = BOOKING_ORDER.reduce((sum, s) => sum + (report.bookingsByStatus[s] ?? 0), 0);
  const empty = maintenanceTotal === 0 && bookingTotal === 0 && report.visitorCount === 0;
  const rangeLabel = `${from} to ${to}`;

  return (
    <>
      {empty && (
        <EmptyState
          title="No data for this range"
          description="No maintenance, visitors, or bookings fell in this date range. Counts below are all zero."
        />
      )}
      <Table caption={`Operational activity, ${rangeLabel}`}>
        <TableHead>
          <TableRow>
            <TableHeaderCell>Metric</TableHeaderCell>
            <TableHeaderCell className="text-right">Count</TableHeaderCell>
          </TableRow>
        </TableHead>
        <TableBody>
          <TableRow>
            <TableCell className="font-medium">Visitors in range</TableCell>
            <TableCell className="text-right tabular-nums">{report.visitorCount}</TableCell>
          </TableRow>
          {MAINTENANCE_ORDER.map((s) => (
            <TableRow key={`maint-${s}`}>
              <TableCell>Maintenance: {MAINTENANCE_STATUS_LABELS[s]}</TableCell>
              <TableCell className="text-right tabular-nums">{report.maintenanceByStatus[s] ?? 0}</TableCell>
            </TableRow>
          ))}
          {BOOKING_ORDER.map((s) => (
            <TableRow key={`booking-${s}`}>
              <TableCell>Bookings: {BOOKING_STATUS_LABELS[s]}</TableCell>
              <TableCell className="text-right tabular-nums">{report.bookingsByStatus[s] ?? 0}</TableCell>
            </TableRow>
          ))}
        </TableBody>
      </Table>
    </>
  );
}

function Figure({ term, value }: { term: string; value: string }): JSX.Element {
  return (
    <div>
      <dt className="text-xs font-medium uppercase tracking-wide text-[var(--color-text-secondary)]">{term}</dt>
      <dd className="mt-1 text-base font-semibold tabular-nums text-[var(--color-text-primary)]">{value}</dd>
    </div>
  );
}

/** "2024-05" -> "May 2024"; blank -> "All periods". */
function periodLabel(period: string): string {
  if (!period) return 'All periods';
  const m = /^(\d{4})-(0[1-9]|1[0-2])$/.exec(period);
  if (!m) return period;
  const month = new Date(Date.UTC(Number(m[1]), Number(m[2]) - 1, 1)).toLocaleDateString('en-IN', {
    month: 'long',
    year: 'numeric',
    timeZone: 'UTC',
  });
  return month;
}

/** The current IST month as a from/to default: first of this month to today (IST). */
function defaultRange(): { from: string; to: string } {
  const now = new Date();
  // Shift to IST (+05:30) so "today" matches the server's business zone.
  const ist = new Date(now.getTime() + (330 + now.getTimezoneOffset()) * 60_000);
  const y = ist.getFullYear();
  const m = String(ist.getMonth() + 1).padStart(2, '0');
  const d = String(ist.getDate()).padStart(2, '0');
  return { from: `${y}-${m}-01`, to: `${y}-${m}-${d}` };
}
