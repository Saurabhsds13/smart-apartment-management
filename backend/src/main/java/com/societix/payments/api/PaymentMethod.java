package com.societix.payments.api;

import java.util.Locale;

/**
 * How the payer handed the money over, as noted by the person recording it (task 25.1; Req 9.4).
 * Every value is a MANUAL entry: none of them means the payment was collected or verified online.
 */
public enum PaymentMethod {
    CASH,
    CHEQUE,
    BANK_TRANSFER,
    /** A UPI transfer the payer reports; recorded by hand, NOT verified through any gateway. */
    UPI,
    OTHER;

    /** @return the database/JSON code, e.g. {@code bank_transfer} */
    public String code() {
        return name().toLowerCase(Locale.ROOT);
    }

    /** @throws IllegalArgumentException if the code is unknown */
    public static PaymentMethod fromCode(String code) {
        return valueOf(code.toUpperCase(Locale.ROOT));
    }
}
