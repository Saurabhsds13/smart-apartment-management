package com.societix.billing.api;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.Map;
import java.util.UUID;

/**
 * An immutable, stored charge-rule version (Req 8.4, BR11). Billing snapshots this onto invoices.
 */
public record ChargeRuleVersionView(
        UUID id,
        UUID chargeRuleId,
        ComputationType computationType,
        BigDecimal amount,
        Map<String, Object> params,
        LocalDate effectiveFrom,
        DiscountType discountType,
        BigDecimal discountValue,
        BigDecimal adjustmentAmount,
        String adjustmentReason,
        OffsetDateTime createdAt) {
}
