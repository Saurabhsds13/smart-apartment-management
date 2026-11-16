package com.societix.payments.api;

import java.util.Locale;

/**
 * The kind of money movement a {@link LedgerEntryView} records (task 25.3; Req 9.7, 9.8). The six
 * entry types form the flat's auditable statement; their {@link #code()} matches the stored token.
 *
 * <p>A ledger amount is SIGNED from the flat's settlement perspective: positive settles dues or
 * adds money/credit for the flat, negative returns or removes it. A {@link #REFUND} is negative; an
 * {@link #ADJUSTMENT} is positive to waive/reduce an invoice's outstanding (or add credit) and
 * negative to correct/increase it.
 */
public enum LedgerEntryType {
    /** A receipt's cash was received for the flat (positive). */
    PAYMENT,
    /** Overpayment excess became unallocated account credit (positive). */
    CREDIT_CREATED,
    /** Part of a receipt reduced one invoice's outstanding (positive). */
    RECEIPT_ALLOCATION,
    /** Unallocated credit reduced one invoice's outstanding (positive). */
    CREDIT_ALLOCATION,
    /** An authorized, explicit adjustment to the flat's dues/credit (signed; reason present). */
    ADJUSTMENT,
    /** Unallocated credit returned to the payer (negative; reason present). */
    REFUND;

    /** @return the JSON/database code, e.g. {@code credit_created}. */
    public String code() {
        return name().toLowerCase(Locale.ROOT);
    }
}
