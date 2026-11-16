package com.societix.communication.internal;

import java.util.Collection;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import com.societix.communication.api.AnnouncementTargetType;
import com.societix.tenancy.api.TenantScopedRepository;

/** Tenant-scoped repository for announcements; every query names the society explicitly. */
public interface AnnouncementRepository extends TenantScopedRepository<Announcement, UUID> {

    Optional<Announcement> findBySocietyIdAndId(UUID societyId, UUID id);

    Page<Announcement> findBySocietyId(UUID societyId, Pageable pageable);

    /**
     * Announcements a resident may see (Req 6.4, 6.5, 6.7): society-wide ones plus those aimed at
     * one of {@code buildingIds} or {@code flatIds}. Callers pass a non-empty collection (a
     * placeholder id when the resident has none) so the IN lists are never empty.
     */
    @Query(value = "select a from Announcement a where a.societyId = :societyId and ("
            + "a.targetType = :society"
            + " or (a.targetType = :building and a.targetId in :buildingIds)"
            + " or (a.targetType = :flat and a.targetId in :flatIds))",
            countQuery = "select count(a) from Announcement a where a.societyId = :societyId and ("
            + "a.targetType = :society"
            + " or (a.targetType = :building and a.targetId in :buildingIds)"
            + " or (a.targetType = :flat and a.targetId in :flatIds))")
    Page<Announcement> findVisibleToResident(
            @Param("societyId") UUID societyId,
            @Param("society") AnnouncementTargetType society,
            @Param("building") AnnouncementTargetType building,
            @Param("flat") AnnouncementTargetType flat,
            @Param("buildingIds") Collection<UUID> buildingIds,
            @Param("flatIds") Collection<UUID> flatIds,
            Pageable pageable);
}
