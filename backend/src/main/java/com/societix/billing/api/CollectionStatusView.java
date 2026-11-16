package com.societix.billing.api;

import java.math.BigDecimal;

import com.societix.common.api.PageResponse;

/**
 * Collection status of the current Society (task 24.1; Req 8.12): one page of per-flat rows plus
 * totals.
 *
 * <p>The totals cover every flat the caller may see for the selected period(s) (the whole Society
 * for Society_Admin/Accountant, the caller's own flats for residents), independent of the text
 * filter and of paging, so they are stable while the user searches or pages. They are exact sums
 * of the per-flat amounts.
 *
 * @param billingPeriod    {@code YYYY-MM}, or {@code null} for all periods
 * @param flatCount        number of flats covered by the totals
 * @param totalInvoiced    exact sum of per-flat invoiced amounts
 * @param totalPaid        exact sum of per-flat paid amounts
 * @param totalOutstanding exact sum of per-flat outstanding amounts
 * @param flats            the requested page of per-flat rows (after the text filter)
 */
public record CollectionStatusView(
        String billingPeriod,
        long flatCount,
        BigDecimal totalInvoiced,
        BigDecimal totalPaid,
        BigDecimal totalOutstanding,
        PageResponse<FlatCollectionStatus> flats) {
}
