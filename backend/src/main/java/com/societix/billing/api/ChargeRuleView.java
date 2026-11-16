package com.societix.billing.api;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

/**
 * A charge rule with its version history.
 *
 * @param currentVersion the version in effect today (IST), or {@code null} if all versions are future-dated
 * @param versions       every stored version, oldest effective date first (prior versions retained)
 */
public record ChargeRuleView(
        UUID id,
        String name,
        boolean active,
        ChargeRuleVersionView currentVersion,
        List<ChargeRuleVersionView> versions,
        OffsetDateTime createdAt) {
}
