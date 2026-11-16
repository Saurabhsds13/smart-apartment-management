package com.societix.payments.api;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

/**
 * Outcome of a credit allocation (task 25.2; Req 9.6): what was applied to each invoice, the total
 * applied, and the credit balance left afterwards. {@code allocatedAmount} equals the sum of the
 * per-invoice {@code allocations} and equals the drop in the flat's credit balance.
 */
public record CreditAllocationResultView(
        UUID creditId,
        UUID flatId,
        List<ReceiptAllocationView> allocations,
        BigDecimal allocatedAmount,
        BigDecimal remainingBalance) {
}
