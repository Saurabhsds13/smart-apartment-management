package com.societix.compliance.internal;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import com.societix.tenancy.api.TenantScopedRepository;

/** Tenant-scoped repository for children's-data flags. */
public interface ChildDataFlagRepository extends TenantScopedRepository<ChildDataFlag, UUID> {

    Optional<ChildDataFlag> findBySocietyIdAndSubjectUserId(UUID societyId, UUID subjectUserId);

    @Query("select f from ChildDataFlag f where f.societyId = :societyId order by f.createdAt")
    List<ChildDataFlag> findAllOf(@Param("societyId") UUID societyId);

    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("delete from ChildDataFlag f where f.societyId = :societyId")
    int deleteAllOf(@Param("societyId") UUID societyId);
}