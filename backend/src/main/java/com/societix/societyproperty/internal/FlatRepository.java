package com.societix.societyproperty.internal;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import com.societix.tenancy.api.TenantScopedRepository;

/** Tenant-scoped repository for flats; every query names the society explicitly. */
public interface FlatRepository extends TenantScopedRepository<Flat, UUID> {

    Optional<Flat> findBySocietyIdAndId(UUID societyId, UUID id);

    Page<Flat> findBySocietyIdAndBuildingId(UUID societyId, UUID buildingId, Pageable pageable);

    Page<Flat> findBySocietyIdAndBuildingIdAndIdentifierContainingIgnoreCase(
            UUID societyId, UUID buildingId, String identifier, Pageable pageable);

    boolean existsBySocietyIdAndBuildingIdAndIdentifierIgnoreCase(UUID societyId, UUID buildingId, String identifier);

    boolean existsBySocietyIdAndBuildingIdAndIdentifierIgnoreCaseAndIdNot(
            UUID societyId, UUID buildingId, String identifier, UUID id);

    long countBySocietyIdAndBuildingId(UUID societyId, UUID buildingId);

    /** Every flat of a society, in id (creation) order, for whole-society runs. */
    List<Flat> findAllBySocietyIdOrderByIdAsc(UUID societyId);

    /** Flat counts per building, for the building list (one query instead of N). */
    @Query("select f.buildingId, count(f) from Flat f "
            + "where f.societyId = :societyId and f.buildingId in :buildingIds group by f.buildingId")
    List<Object[]> countByBuilding(@Param("societyId") UUID societyId,
                                   @Param("buildingIds") Collection<UUID> buildingIds);
}
