package com.societix.payments.internal;

import java.util.Locale;

/**
 * The kinds of money movement journalled in {@link PaymentLedgerEntry} (task 25.3; Req 9.7, 9.8).
 * The database stores the lowercase {@link #code()} (CHECK {@code ck_payment_ledger_entry_type}).
 *
 * <p>The {@code amount} of a ledger row is SIGNED from the flat's settlement perspective: a
 * positive amount settles dues or adds money/credit for the flat; a negative amount returns or
 * removes it (see V22 and {@link PaymentLedgerEntry}).
 */
enum LedgerEntryType {
    /** A receipt's cash was received for the flat (positive). */
    PAYMENT,
    /** Overpayment excess became unallocated account credit (positive). */
    CREDIT_CREATED,
    /** Part of a receipt reduced one invoice's outstanding (positive). */
    RECEIPT_ALLOCATION,
    /** Unallocated credit reduced one invoice's outstanding (positive). */
    CREDIT_ALLOCATION,
    /** An authorized, explicit adjustment to the flat's dues/credit (signed; reason required). */
    ADJUSTMENT,
    /** Unallocated credit returned to the payer (negative; reason required). */
    REFUND;

    /** @return the database/JSON code, e.g. {@code credit_created}. */
    String code() {
        return name().toLowerCase(Locale.ROOT);
    }
}
