package com.societix.billing.api;

import java.math.BigDecimal;
import java.util.UUID;

/**
 * Collection status of one flat (task 24.1; Req 8.12). Amounts are whole paisa at scale 2.
 *
 * @param invoiced     sum of the flat's non-void invoice totals in the selected period(s)
 * @param paid         amount allocated against those invoices (see {@link PaidAmountProvider})
 * @param outstanding  {@code invoiced - paid}, never below zero
 * @param invoiceCount number of non-void invoices counted
 */
public record FlatCollectionStatus(
        UUID flatId,
        String flatIdentifier,
        String buildingName,
        BigDecimal invoiced,
        BigDecimal paid,
        BigDecimal outstanding,
        long invoiceCount,
        CollectionState status) {
}
