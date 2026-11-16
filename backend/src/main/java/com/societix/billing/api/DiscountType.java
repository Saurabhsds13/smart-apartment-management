package com.societix.billing.api;

import java.util.Locale;

/** Kind of authorized discount configured on a charge-rule version (Req 8.3, RD5). */
public enum DiscountType {
    /** {@code discountValue} is a percentage of the computed charge, in (0, 100]. */
    PERCENT,
    /** {@code discountValue} is a fixed INR amount (whole paisa) off the computed charge. */
    FIXED;

    /** @return the database/JSON code, e.g. {@code percent} */
    public String code() {
        return name().toLowerCase(Locale.ROOT);
    }

    /**
     * @param code a database code such as {@code fixed}
     * @return the matching type
     */
    public static DiscountType fromCode(String code) {
        return valueOf(code.toUpperCase(Locale.ROOT));
    }
}
