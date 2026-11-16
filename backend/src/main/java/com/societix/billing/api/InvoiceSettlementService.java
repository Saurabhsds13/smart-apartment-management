package com.societix.billing.api;

import java.util.Collection;
import java.util.List;
import java.util.UUID;

/**
 * Service-provider interface through which the payments module settles invoices (task 25.1;
 * Req 9.1, 9.5, 9.6). Billing owns the invoice; payments owns the money that settles it, so
 * billing exposes only <em>locking reads</em> and a <em>status update</em> here and never learns
 * about receipts (payments depends on billing, never the reverse).
 *
 * <p><b>Protocol (concurrency safety):</b> inside ONE transaction the caller (1) locks the invoices
 * it will settle with {@link #lockInvoices} / {@link #lockOpenInvoicesOfFlat} (row locks, ordered by
 * period then id so concurrent settlements cannot deadlock), (2) computes each invoice's
 * outstanding balance as {@code total - allocations already stored}, which is race-free because
 * competing allocators block on the same row locks, (3) stores its allocations and (4) calls
 * {@link #updateStatus}. The billed facts never change (Req 8.7, BR12); only the status moves.
 *
 * <p>No permission check is performed here: the calling module has already authorized the actor.
 * All operations are scoped to the current Society (Req 1.1) and require an active transaction.
 */
public interface InvoiceSettlementService {

    /**
     * Non-locking read of the invoices of the current Society with the given ids (any status),
     * ordered by billing period then id. Unknown ids and ids of other Societies are absent. Used by
     * read models such as the paid-amount SPI to learn each invoice's period and void status.
     */
    List<PayableInvoice> findInvoices(Collection<UUID> invoiceIds);

    /**
     * Locks and returns the invoices of the current Society with the given ids, any status, ordered
     * by billing period then id. Unknown ids and ids of other Societies are simply absent.
     */
    List<PayableInvoice> lockInvoices(Collection<UUID> invoiceIds);

    /**
     * Locks and returns the flat's invoices that can still be paid ({@code issued} or
     * {@code partially_paid}; never {@code void}), oldest billing period first.
     */
    List<PayableInvoice> lockOpenInvoicesOfFlat(UUID flatId);

    /**
     * Moves a locked invoice to {@code issued}, {@code partially_paid} or {@code paid}.
     *
     * @throws IllegalArgumentException if the status is {@code void}
     * @throws com.societix.common.api.NotFoundException if the invoice is not in this Society
     * @throws com.societix.common.api.ConflictException if the invoice is void
     */
    void updateStatus(UUID invoiceId, InvoiceStatus status);
}
