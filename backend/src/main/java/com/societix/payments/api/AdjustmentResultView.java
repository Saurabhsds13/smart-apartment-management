package com.societix.payments.api;

import java.math.BigDecimal;
import java.util.UUID;

/**
 * Outcome of an adjustment (task 25.3; Req 9.8). Reports the ledger entry created, the invoice it
 * targeted (if any) and the flat's credit balance afterwards. The invoice's billed total and lines
 * are unchanged (Req 9.8, BR12).
 *
 * @param ledgerEntryId  the created {@code adjustment} ledger entry
 * @param flatId         the adjusted flat
 * @param invoiceId      the adjusted invoice, or {@code null} for a flat-level credit adjustment
 * @param amount         the signed whole-paisa adjustment amount
 * @param creditBalance  the flat's unallocated credit balance after the adjustment
 */
public record AdjustmentResultView(
        UUID ledgerEntryId,
        UUID flatId,
        UUID invoiceId,
        BigDecimal amount,
        BigDecimal creditBalance) {
}
