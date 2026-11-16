package com.societix.billing.api;

import java.math.BigDecimal;
import java.util.Map;
import java.util.UUID;

/**
 * One stored line of an invoice (Req 8.6, 8.10). {@code amount} is a non-negative magnitude whose
 * direction is given by {@code lineType}; {@code calcInput} is the per-line calculation snapshot
 * (monetary and area inputs as decimal strings).
 */
public record InvoiceLineView(
        UUID id,
        int lineNo,
        InvoiceLineType lineType,
        String description,
        BigDecimal amount,
        UUID ruleVersionId,
        Map<String, Object> calcInput) {
}
