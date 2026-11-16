package com.societix.payments.api;

import java.math.BigDecimal;
import java.util.UUID;

/**
 * Outcome of a refund (task 25.3; Req 9.7). Reports the ledger entry created, the refunded amount
 * (as a positive magnitude) and the flat's remaining unallocated credit balance.
 *
 * @param ledgerEntryId   the created {@code refund} ledger entry
 * @param flatId          the refunded flat
 * @param refundedAmount  the positive whole-paisa amount returned to the payer
 * @param creditBalance   the flat's unallocated credit balance after the refund (never negative)
 */
public record RefundResultView(
        UUID ledgerEntryId,
        UUID flatId,
        BigDecimal refundedAmount,
        BigDecimal creditBalance) {
}
