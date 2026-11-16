package com.societix.billing.api;

import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * A stored invoice with its lines and rule snapshot (Req 8.6, 8.10, 22.5). {@code total} equals the
 * signed sum of the line amounts exactly; {@code ruleSnapshot} holds the applied charge-rule
 * versions and calculation inputs. {@code billingPeriod} is {@code YYYY-MM}.
 */
public record InvoiceView(
        UUID id,
        UUID flatId,
        String flatIdentifier,
        String buildingName,
        String billingPeriod,
        BigDecimal total,
        InvoiceStatus status,
        List<InvoiceLineView> lines,
        Map<String, Object> ruleSnapshot,
        OffsetDateTime createdAt,
        long version) {
}
