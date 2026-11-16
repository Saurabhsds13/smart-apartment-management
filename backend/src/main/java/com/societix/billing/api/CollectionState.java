package com.societix.billing.api;

/**
 * Collection label of one flat in the collection-status read model (task 24.1; Req 8.12).
 */
public enum CollectionState {
    /** No non-void invoice in the selected period(s). */
    NOT_BILLED,
    /** Invoiced, nothing paid yet. */
    UNPAID,
    /** Some, but not all, of the invoiced amount paid. */
    PARTIALLY_PAID,
    /** Nothing outstanding (including invoices that totalled zero). */
    PAID;

    /**
     * Derives the label from a flat's figures.
     *
     * @param invoiceCount number of non-void invoices
     * @param paidPositive whether anything was paid
     * @param outstandingPositive whether anything is still outstanding
     */
    public static CollectionState of(long invoiceCount, boolean paidPositive, boolean outstandingPositive) {
        if (invoiceCount == 0) {
            return NOT_BILLED;
        }
        if (!outstandingPositive) {
            return PAID;
        }
        return paidPositive ? PARTIALLY_PAID : UNPAID;
    }
}
