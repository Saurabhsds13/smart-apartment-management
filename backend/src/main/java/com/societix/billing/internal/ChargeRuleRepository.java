package com.societix.billing.internal;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;

import com.societix.tenancy.api.TenantScopedRepository;

/**
 * Tenant-scoped repository for charge rules. Every query names the society explicitly as a third
 * safeguard on top of the Hibernate filter and RLS.
 */
public interface ChargeRuleRepository extends TenantScopedRepository<ChargeRule, UUID> {

    Optional<ChargeRule> findBySocietyIdAndId(UUID societyId, UUID id);

    Page<ChargeRule> findBySocietyId(UUID societyId, Pageable pageable);

    List<ChargeRule> findBySocietyIdAndActiveTrue(UUID societyId);

    boolean existsBySocietyIdAndNameIgnoreCase(UUID societyId, String name);

    boolean existsBySocietyIdAndNameIgnoreCaseAndIdNot(UUID societyId, String name, UUID id);
}
