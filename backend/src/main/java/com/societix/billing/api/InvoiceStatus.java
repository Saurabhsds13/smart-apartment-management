package com.societix.billing.api;

import java.util.Locale;

/**
 * Lifecycle status of an invoice (task 23.2). Generation always creates {@link #ISSUED} invoices;
 * the payment module (task 25.x) moves them to {@link #PARTIALLY_PAID} / {@link #PAID}. The billed
 * facts (flat, period, total, lines, snapshot) never change whatever the status (Req 8.7, BR12).
 */
public enum InvoiceStatus {
    ISSUED,
    PARTIALLY_PAID,
    PAID,
    VOID;

    /** @return the database/JSON code, e.g. {@code partially_paid} */
    public String code() {
        return name().toLowerCase(Locale.ROOT);
    }

    /**
     * @param code a database code such as {@code issued}
     * @return the matching status
     * @throws IllegalArgumentException if the code is unknown
     */
    public static InvoiceStatus fromCode(String code) {
        return valueOf(code.toUpperCase(Locale.ROOT));
    }
}
