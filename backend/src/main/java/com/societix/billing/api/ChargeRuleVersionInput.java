package com.societix.billing.api;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Map;

/**
 * Terms of a charge-rule version to configure (Req 8.2-8.4, RD5).
 *
 * @param computationType  how the charge is computed (required)
 * @param amount           INR amount, &gt; 0 and a whole number of paisa (required; Req 8.2)
 * @param params           optional rule-type parameters (JSON object), e.g. applicability filters
 * @param effectiveFrom    date from which this version applies (required; Req 8.4)
 * @param discountType     optional authorized discount kind; requires {@code discountValue}
 * @param discountValue    percent in (0, 100] or fixed INR amount &gt; 0 in whole paisa
 * @param adjustmentAmount optional signed, non-zero INR adjustment in whole paisa
 * @param adjustmentReason required iff a discount or adjustment is present (explicit, audited)
 */
public record ChargeRuleVersionInput(
        ComputationType computationType,
        BigDecimal amount,
        Map<String, Object> params,
        LocalDate effectiveFrom,
        DiscountType discountType,
        BigDecimal discountValue,
        BigDecimal adjustmentAmount,
        String adjustmentReason) {

    /** Convenience for a version without discount or adjustment. */
    public static ChargeRuleVersionInput of(ComputationType type, BigDecimal amount, LocalDate effectiveFrom) {
        return new ChargeRuleVersionInput(type, amount, null, effectiveFrom, null, null, null, null);
    }
}
