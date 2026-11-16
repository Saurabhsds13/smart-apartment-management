package com.societix.billing.api;

import java.time.YearMonth;

/**
 * Report-facing financial aggregate of the current Society (task 31.1; Req 14.1, 14.2), consumed by
 * the reporting module to build financial/collection reports.
 *
 * <p><strong>Authorization.</strong> This is a read-model source, not a user-facing endpoint: like
 * {@link PaidAmountProvider}, it performs <em>no</em> permission check of its own. The caller (the
 * reporting module) has already authorized the read with {@code REPORT_GENERATE}. This is why it is
 * distinct from {@link CollectionStatusService}, which enforces {@code DUES_VIEW} and therefore
 * fails closed for an Auditor — an Auditor holds {@code REPORT_GENERATE} but not {@code DUES_VIEW},
 * so the report must not route through the dues-view read model.
 *
 * <p><strong>Tenant scope (Req 1.1, 14.1).</strong> There is no society parameter: the figures are
 * always the server-derived Tenant_Context's, aggregated over the same tenant-scoped invoice query
 * the collection-status read model uses (so a report can never reference another Society). The
 * implementation runs inside the caller's read-only transaction and arms tenant isolation itself.
 *
 * <p><strong>Reconciliation (Req 14.2).</strong> The returned {@link FinancialReportTotals} satisfy
 * {@code invoiced - paid == outstanding} per flat and in aggregate, at exact paisa precision, with
 * society totals equal to the sum of the per-flat rows. Void invoices are excluded.
 */
public interface FinancialReportSource {

    /**
     * Financial totals of the current Society for {@code period}, or for all periods when
     * {@code period} is {@code null}.
     *
     * @param period the billing period, or {@code null} for all periods
     * @return the reconciled society financial totals and per-flat rows (zeros / empty rows when no
     *         qualifying records exist, never an error; Req 14.5)
     */
    FinancialReportTotals financialTotals(YearMonth period);
}
