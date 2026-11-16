package com.societix.payments.api;

import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.UUID;

/**
 * One entry of a flat's auditable payment ledger (task 25.3; Req 9.7, 9.8). The ledger is read
 * chronologically (oldest first) as the flat's statement. {@code amount} is signed per the
 * {@link LedgerEntryType} documentation; {@code invoiceId} is present for allocation and
 * invoice-scoped adjustment entries and {@code null} otherwise; {@code reason} is present for
 * adjustments and refunds and {@code null} otherwise.
 *
 * @param id         the ledger entry id
 * @param flatId     the flat the movement belongs to
 * @param entryType  the kind of movement
 * @param amount     the signed whole-paisa amount
 * @param refId      the source row id (receipt, credit entry, allocation or account credit)
 * @param invoiceId  the affected invoice, when the movement targets one
 * @param reason     the human justification (adjustments and refunds only)
 * @param createdAt  when the movement was journalled (UTC)
 */
public record LedgerEntryView(
        UUID id,
        UUID flatId,
        LedgerEntryType entryType,
        BigDecimal amount,
        UUID refId,
        UUID invoiceId,
        String reason,
        OffsetDateTime createdAt) {
}
