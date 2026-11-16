package com.societix.billing.api;

import java.math.BigDecimal;
import java.util.List;

/**
 * Society-wide financial figures for a report (task 31.1; Req 14.1, 14.2), covering every flat of
 * the current Society (Tenant_Context) for the selected period(s).
 *
 * <p><strong>Reconciliation identity (exact at paisa precision).</strong> The per-flat
 * {@link FinancialReportRow rows} are the source of truth; the three society totals are the exact
 * sums of the corresponding per-flat amounts ({@link com.societix.common.api.Money#sumLines}), and
 * for every row and for the totals {@code invoiced - paid == outstanding}. Because an allocation
 * never drives an invoice balance below zero (Req 9.5, 9.6), {@code paid <= invoiced} always, so
 * the identity holds without a floor adjusting any figure. Void invoices are never counted. When no
 * flat has any invoice, every amount is {@link com.societix.common.api.Money#ZERO} and {@code rows}
 * reflects the (possibly zero) flats with all-zero figures (Req 14.5).
 *
 * @param flatCount        number of flats covered
 * @param totalInvoiced    exact sum of per-flat invoiced amounts
 * @param totalPaid        exact sum of per-flat paid amounts (receipt + credit allocations)
 * @param totalOutstanding exact sum of per-flat outstanding amounts
 * @param rows             per-flat rows, ordered by building then flat identifier
 */
public record FinancialReportTotals(
        long flatCount,
        BigDecimal totalInvoiced,
        BigDecimal totalPaid,
        BigDecimal totalOutstanding,
        List<FinancialReportRow> rows) {

    public FinancialReportTotals {
        rows = rows == null ? List.of() : List.copyOf(rows);
    }
}
