package com.societix.societyproperty.internal;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;

import com.societix.tenancy.api.TenantScopedRepository;

/**
 * Tenant-scoped repository for buildings. Every query also names the society explicitly as a third
 * safeguard on top of the Hibernate filter and RLS.
 */
public interface BuildingRepository extends TenantScopedRepository<Building, UUID> {

    Optional<Building> findBySocietyIdAndId(UUID societyId, UUID id);

    Page<Building> findBySocietyId(UUID societyId, Pageable pageable);

    /** Every building of a society (unpaged), e.g. to name the flats of a whole-society listing. */
    List<Building> findAllBySocietyId(UUID societyId);

    Page<Building> findBySocietyIdAndNameContainingIgnoreCase(UUID societyId, String name, Pageable pageable);

    boolean existsBySocietyIdAndNameIgnoreCase(UUID societyId, String name);

    boolean existsBySocietyIdAndNameIgnoreCaseAndIdNot(UUID societyId, String name, UUID id);
}
