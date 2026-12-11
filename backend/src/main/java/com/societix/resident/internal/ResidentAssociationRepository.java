package com.societix.resident.internal;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import com.societix.resident.api.ResidentRelation;
import com.societix.tenancy.api.TenantScopedRepository;

/** Tenant-scoped repository for resident associations; every query names the society explicitly. */
public interface ResidentAssociationRepository extends TenantScopedRepository<ResidentAssociation, UUID> {

    Optional<ResidentAssociation> findBySocietyIdAndId(UUID societyId, UUID id);

    List<ResidentAssociation> findBySocietyIdAndFlatId(UUID societyId, UUID flatId);

    List<ResidentAssociation> findBySocietyIdAndUserIdAndEndAtIsNull(UUID societyId, UUID userId);

    List<ResidentAssociation> findBySocietyIdAndFlatIdAndEndAtIsNull(UUID societyId, UUID flatId);

    boolean existsBySocietyIdAndFlatIdAndEndAtIsNull(UUID societyId, UUID flatId);

    boolean existsBySocietyIdAndFlatIdAndRelationAndEndAtIsNull(
            UUID societyId, UUID flatId, ResidentRelation relation);

    boolean existsBySocietyIdAndFlatIdAndUserIdAndEndAtIsNull(UUID societyId, UUID flatId, UUID userId);

    Optional<ResidentAssociation> findBySocietyIdAndFlatIdAndUserIdAndEndAtIsNull(
            UUID societyId, UUID flatId, UUID userId);

    List<ResidentAssociation> findBySocietyIdAndParentAssociationIdAndEndAtIsNull(
            UUID societyId, UUID parentAssociationId);

    Page<ResidentAssociation> findBySocietyIdAndEndAtIsNull(UUID societyId, Pageable pageable);

    Page<ResidentAssociation> findBySocietyIdAndEndAtIsNullAndUserIdIn(
            UUID societyId, Collection<UUID> userIds, Pageable pageable);

    // Audience lookups for announcement targeting (task 19.1; Req 6.3-6.5, 6.7).

    @Query("select distinct a.userId from ResidentAssociation a "
            + "where a.societyId = :societyId and a.endAt is null")
    List<UUID> findActiveUserIds(@Param("societyId") UUID societyId);

    @Query("select distinct a.userId from ResidentAssociation a "
            + "where a.societyId = :societyId and a.endAt is null and a.flatId in :flatIds")
    List<UUID> findActiveUserIdsInFlats(@Param("societyId") UUID societyId,
                                        @Param("flatIds") Collection<UUID> flatIds);

    @Query("select distinct a.flatId from ResidentAssociation a "
            + "where a.societyId = :societyId and a.endAt is null and a.userId = :userId")
    List<UUID> findActiveFlatIdsOfUser(@Param("societyId") UUID societyId, @Param("userId") UUID userId);
}
