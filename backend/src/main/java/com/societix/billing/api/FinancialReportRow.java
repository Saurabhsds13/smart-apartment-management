package com.societix.billing.api;

import java.math.BigDecimal;
import java.util.UUID;

/**
 * One flat's financial figures for a report (task 31.1; Req 14.1, 14.2). Amounts are whole paisa
 * at scale 2 and satisfy {@code outstanding == invoiced - paid} exactly (floored at zero per the
 * allocation rules, Req 9.5, 9.6).
 *
 * @param flatId         the flat
 * @param flatIdentifier the flat's human identifier (e.g. {@code A-101})
 * @param buildingName   the flat's building name
 * @param invoiced       sum of the flat's non-void invoice totals in the selected period(s)
 * @param paid           amount allocated against those invoices (receipt + credit allocations)
 * @param outstanding    {@code invoiced - paid}, never below zero
 * @param invoiceCount   number of non-void invoices counted
 */
public record FinancialReportRow(
        UUID flatId,
        String flatIdentifier,
        String buildingName,
        BigDecimal invoiced,
        BigDecimal paid,
        BigDecimal outstanding,
        long invoiceCount) {
}
