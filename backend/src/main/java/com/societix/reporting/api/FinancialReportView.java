package com.societix.reporting.api;

import java.math.BigDecimal;
import java.util.List;

import com.societix.billing.api.FinancialReportRow;

/**
 * A financial/collection report for the current Society (task 31.1; Req 14.1-14.6).
 *
 * <p><strong>Reconciliation identity (exact at paisa precision, Req 14.2).</strong> For every
 * {@link FinancialReportRow row} and for the society totals, {@code invoiced - paid == outstanding}
 * holds exactly, and each society total equals the exact sum of the corresponding per-flat amounts
 * ({@code totalInvoiced == Σ row.invoiced}, likewise paid and outstanding). "Paid" is the amount
 * allocated against non-void invoices (receipt + credit allocations); void invoices are never
 * counted. These amounts reconcile to the underlying invoices and receipts to one-paisa precision.
 *
 * <p><strong>Zero-state (Req 14.5).</strong> When no qualifying records exist, every total is
 * {@code 0.00} and {@code rows} contains the Society's flats with all-zero figures (or is empty if
 * the Society has no flats) — a well-formed report of zeros, not an error.
 *
 * @param period           {@code YYYY-MM}, or {@code null} for all periods
 * @param flatCount        number of flats covered
 * @param totalInvoiced    exact sum of per-flat invoiced amounts
 * @param totalPaid        exact sum of per-flat paid amounts
 * @param totalOutstanding exact sum of per-flat outstanding amounts
 * @param rows             per-flat rows, ordered by building then flat identifier
 */
public record FinancialReportView(
        String period,
        long flatCount,
        BigDecimal totalInvoiced,
        BigDecimal totalPaid,
        BigDecimal totalOutstanding,
        List<FinancialReportRow> rows) {

    public FinancialReportView {
        rows = rows == null ? List.of() : List.copyOf(rows);
    }
}
