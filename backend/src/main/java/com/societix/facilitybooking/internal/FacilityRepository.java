package com.societix.facilitybooking.internal;

import java.util.Optional;
import java.util.UUID;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;

import com.societix.tenancy.api.TenantScopedRepository;

/**
 * Tenant-scoped repository for facilities. Every query names the society explicitly as a third
 * safeguard on top of the Hibernate filter and RLS. Derived {@code Containing} queries escape LIKE
 * wildcards in the search fragment.
 */
public interface FacilityRepository extends TenantScopedRepository<Facility, UUID> {

    Optional<Facility> findBySocietyIdAndId(UUID societyId, UUID id);

    Page<Facility> findBySocietyId(UUID societyId, Pageable pageable);

    Page<Facility> findBySocietyIdAndActiveTrue(UUID societyId, Pageable pageable);

    Page<Facility> findBySocietyIdAndNameContainingIgnoreCase(UUID societyId, String name, Pageable pageable);

    Page<Facility> findBySocietyIdAndActiveTrueAndNameContainingIgnoreCase(UUID societyId, String name,
                                                                           Pageable pageable);

    boolean existsBySocietyIdAndNameIgnoreCase(UUID societyId, String name);

    boolean existsBySocietyIdAndNameIgnoreCaseAndIdNot(UUID societyId, String name, UUID id);
}
