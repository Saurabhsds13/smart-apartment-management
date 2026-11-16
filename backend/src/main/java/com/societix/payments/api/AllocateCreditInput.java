package com.societix.payments.api;

import java.util.List;
import java.util.UUID;

/**
 * Input of {@link PaymentService#allocateCredit} (task 25.2; Req 9.6).
 *
 * @param flatId     the flat whose unallocated credit is being applied
 * @param invoiceIds optional: the invoices to settle, oldest billing period first; when empty or
 *                   {@code null} every open invoice of the flat is a target. Each target receives
 *                   {@code min(remaining credit, invoice outstanding)} so no invoice drops below
 *                   zero and the credit balance is never overdrawn.
 */
public record AllocateCreditInput(UUID flatId, List<UUID> invoiceIds) {
}
