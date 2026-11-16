package com.societix.billing.api;

import java.util.Locale;

/**
 * How a charge-rule version computes a flat's charge (Req 8.3, RD5; design "Per rule type").
 *
 * <ul>
 *   <li>{@link #EQUAL_PER_UNIT}: {@code amount} is the society total, split equally across applicable flats.</li>
 *   <li>{@link #AREA_BASED}: {@code amount} is a rate per sq ft, multiplied by the flat's area.</li>
 *   <li>{@link #FIXED_PER_UNIT}: {@code amount} is charged to each applicable flat.</li>
 *   <li>{@link #RECURRING}: {@code amount} is charged each period while the version is effective.</li>
 *   <li>{@link #ONE_TIME}: {@code amount} is charged once, in the period the version becomes effective.</li>
 * </ul>
 */
public enum ComputationType {
    EQUAL_PER_UNIT,
    AREA_BASED,
    FIXED_PER_UNIT,
    RECURRING,
    ONE_TIME;

    /** @return the database/JSON code, e.g. {@code equal_per_unit} */
    public String code() {
        return name().toLowerCase(Locale.ROOT);
    }

    /**
     * @param code a database code such as {@code area_based}
     * @return the matching type
     * @throws IllegalArgumentException if the code is unknown
     */
    public static ComputationType fromCode(String code) {
        return valueOf(code.toUpperCase(Locale.ROOT));
    }
}
