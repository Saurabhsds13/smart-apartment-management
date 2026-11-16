package com.societix.maintenance.internal;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import com.societix.maintenance.api.MaintenanceStatus;
import com.societix.tenancy.api.TenantScopedRepository;

/** Tenant-scoped repository for maintenance requests; every query names the society explicitly. */
public interface MaintenanceRequestRepository extends TenantScopedRepository<MaintenanceRequest, UUID> {

    Optional<MaintenanceRequest> findBySocietyIdAndId(UUID societyId, UUID id);

    Page<MaintenanceRequest> findBySocietyId(UUID societyId, Pageable pageable);

    Page<MaintenanceRequest> findBySocietyIdAndStatus(UUID societyId, MaintenanceStatus status, Pageable pageable);

    /** Requests raised by or assigned to {@code userId}. */
    @Query("select r from MaintenanceRequest r where r.societyId = :societyId "
            + "and (r.requestedByUserId = :userId or r.assigneeUserId = :userId)")
    Page<MaintenanceRequest> findInvolving(@Param("societyId") UUID societyId,
                                           @Param("userId") UUID userId,
                                           Pageable pageable);

    /** Requests of one status raised by or assigned to {@code userId}. */
    @Query("select r from MaintenanceRequest r where r.societyId = :societyId "
            + "and (r.requestedByUserId = :userId or r.assigneeUserId = :userId) "
            + "and r.status = :status")
    Page<MaintenanceRequest> findInvolvingWithStatus(@Param("societyId") UUID societyId,
                                                     @Param("userId") UUID userId,
                                                     @Param("status") MaintenanceStatus status,
                                                     Pageable pageable);

    /**
     * Report aggregate (task 31.1; Req 14.1): count of requests per status for one Society,
     * computed in the database. Statuses with no requests are simply absent from the result; the
     * caller fills them with zero.
     */
    @Query("select r.status as status, count(r) as total from MaintenanceRequest r "
            + "where r.societyId = :societyId group by r.status")
    List<StatusCount<MaintenanceStatus>> countByStatus(@Param("societyId") UUID societyId);

    /** Projection for the {@link #countByStatus(UUID)} aggregate. */
    interface StatusCount<S> {
        S getStatus();

        long getTotal();
    }
}
