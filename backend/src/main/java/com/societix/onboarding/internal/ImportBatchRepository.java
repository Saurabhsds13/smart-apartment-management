package com.societix.onboarding.internal;

import java.util.List;
import java.util.UUID;

import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import com.societix.tenancy.api.TenantScopedRepository;

/** Tenant-scoped repository for import batches; every query names the society explicitly. */
public interface ImportBatchRepository extends TenantScopedRepository<ImportBatch, UUID> {

    @Query("select b from ImportBatch b where b.societyId = :societyId order by b.createdAt desc")
    List<ImportBatch> findAllOf(@Param("societyId") UUID societyId);

    /** Tenant-termination deletion (Req 25.9); run inside the society's armed job scope. */
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("delete from ImportBatch b where b.societyId = :societyId")
    int deleteAllOf(@Param("societyId") UUID societyId);
}