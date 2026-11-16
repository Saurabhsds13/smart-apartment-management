package com.societix.billing.internal;

import java.time.LocalDate;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import com.societix.tenancy.api.TenantScopedRepository;

/**
 * Tenant-scoped repository for append-only charge-rule versions. Exposes no update path; the
 * inherited delete methods must never be called (the database trigger rejects them anyway).
 */
public interface ChargeRuleVersionRepository extends TenantScopedRepository<ChargeRuleVersion, UUID> {

    /** Full history of one rule, oldest effective date first. */
    List<ChargeRuleVersion> findBySocietyIdAndChargeRuleIdOrderByEffectiveFromAsc(UUID societyId, UUID chargeRuleId);

    /** Histories of several rules (list pages), oldest effective date first. */
    List<ChargeRuleVersion> findBySocietyIdAndChargeRuleIdInOrderByEffectiveFromAsc(
            UUID societyId, Collection<UUID> chargeRuleIds);

    /** The version in effect on a date: the latest effective_from on or before it. */
    Optional<ChargeRuleVersion> findFirstBySocietyIdAndChargeRuleIdAndEffectiveFromLessThanEqualOrderByEffectiveFromDesc(
            UUID societyId, UUID chargeRuleId, LocalDate date);

    boolean existsBySocietyIdAndChargeRuleIdAndEffectiveFrom(UUID societyId, UUID chargeRuleId, LocalDate effectiveFrom);
}
