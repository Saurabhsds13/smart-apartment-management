package com.societix.compliance.internal;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import com.societix.compliance.api.GrievanceStatus;
import com.societix.tenancy.api.TenantScopedRepository;

/** Tenant-scoped repository for grievances; every query names the society explicitly. */
public interface GrievanceRepository extends TenantScopedRepository<Grievance, UUID> {

    Optional<Grievance> findBySocietyIdAndId(UUID societyId, UUID id);

    @Query("select g from Grievance g where g.societyId = :societyId and g.status in :statuses")
    Page<Grievance> findByStatuses(@Param("societyId") UUID societyId,
                                   @Param("statuses") Collection<GrievanceStatus> statuses,
                                   Pageable pageable);

    @Query("select g from Grievance g where g.societyId = :societyId and g.raisedByUserId = :userId")
    Page<Grievance> findRaisedBy(@Param("societyId") UUID societyId,
                                 @Param("userId") UUID userId, Pageable pageable);

    @Query("select g from Grievance g where g.societyId = :societyId order by g.createdAt")
    List<Grievance> findAllOf(@Param("societyId") UUID societyId);

    /** Tenant-termination deletion (Req 25.9); run inside the society's armed job scope. */
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("delete from Grievance g where g.societyId = :societyId")
    int deleteAllOf(@Param("societyId") UUID societyId);
}