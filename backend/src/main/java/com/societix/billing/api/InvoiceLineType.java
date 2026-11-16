package com.societix.billing.api;

import java.math.BigDecimal;
import java.util.Locale;

/**
 * Kind of an invoice line (task 23.2; Req 8.3, 8.10; design "Per rule type").
 *
 * <p>Every stored line amount is a non-negative magnitude (Req 8.10). The type gives the line's
 * direction in the invoice total: {@link #CHARGE} and {@link #ADJUSTMENT_INCREASE} add,
 * {@link #DISCOUNT} and {@link #ADJUSTMENT_DECREASE} deduct. Authorized discounts and adjustments
 * are therefore always explicit lines, never silently folded into a charge.
 */
public enum InvoiceLineType {
    /** The computed charge of a charge-rule version. */
    CHARGE(false),
    /** An authorized discount on a rule's charge (percent or fixed), clamped to the charge. */
    DISCOUNT(true),
    /** An authorized positive adjustment (surcharge) on a rule's charge. */
    ADJUSTMENT_INCREASE(false),
    /** An authorized negative adjustment on a rule's charge, clamped so the rule nets to >= 0. */
    ADJUSTMENT_DECREASE(true);

    private final boolean deduction;

    InvoiceLineType(boolean deduction) {
        this.deduction = deduction;
    }

    /** @return whether this line is deducted from the invoice total */
    public boolean isDeduction() {
        return deduction;
    }

    /** @return the line's signed contribution to the invoice total */
    public BigDecimal signed(BigDecimal amount) {
        return deduction ? amount.negate() : amount;
    }

    /** @return the database/JSON code, e.g. {@code adjustment_increase} */
    public String code() {
        return name().toLowerCase(Locale.ROOT);
    }

    /**
     * @param code a database code such as {@code discount}
     * @return the matching type
     * @throws IllegalArgumentException if the code is unknown
     */
    public static InvoiceLineType fromCode(String code) {
        return valueOf(code.toUpperCase(Locale.ROOT));
    }
}
