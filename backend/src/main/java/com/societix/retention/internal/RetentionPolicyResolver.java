package com.societix.retention.internal;

import java.util.Optional;
import java.util.UUID;

import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import com.societix.retention.api.RetentionCategory;

/**
 * Resolves the <strong>effective</strong> retention window for a {@code (society, category)} pair
 * (task 35.1; Req 18.4, 25.5), following the precedence:
 *
 * <ol>
 *   <li>a per-society override row, if one is configured and enabled;</li>
 *   <li>otherwise the platform-default (null-society) row, if enabled;</li>
 *   <li>otherwise the category's code-level approved default (RD4), which is also what V23 seeds as
 *       the platform-default row — so the code default is the safety net if the seed row is ever
 *       removed.</li>
 * </ol>
 *
 * <p>A disabled policy row means "do not purge this category" and is surfaced as an empty resolution
 * so the caller skips (and still records a run with zero removals).
 */
@Component
class RetentionPolicyResolver {

    private final RetentionPolicyRepository policies;

    RetentionPolicyResolver(RetentionPolicyRepository policies) {
        this.policies = policies;
    }

    /**
     * The effective retention window in days, or empty when the resolved policy is disabled.
     */
    @Transactional(readOnly = true)
    Optional<Integer> resolveRetentionDays(UUID societyId, RetentionCategory category) {
        Optional<RetentionPolicy> override = policies.findOverride(societyId, category.dbValue());
        if (override.isPresent()) {
            RetentionPolicy p = override.get();
            return p.isEnabled() ? Optional.of(p.getRetentionDays()) : Optional.empty();
        }
        Optional<RetentionPolicy> platformDefault = policies.findPlatformDefault(category.dbValue());
        if (platformDefault.isPresent()) {
            RetentionPolicy p = platformDefault.get();
            return p.isEnabled() ? Optional.of(p.getRetentionDays()) : Optional.empty();
        }
        // No policy row at all: fall back to the code-level approved default (RD4).
        return Optional.of(category.defaultRetentionDays());
    }
}
