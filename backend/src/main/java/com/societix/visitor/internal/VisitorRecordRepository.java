package com.societix.visitor.internal;

import java.time.OffsetDateTime;
import java.util.Collection;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import com.societix.tenancy.api.TenantScopedRepository;
import com.societix.visitor.api.VisitorStatus;

/** Tenant-scoped repository for visitor records; every query names the society explicitly. */
public interface VisitorRecordRepository extends TenantScopedRepository<VisitorRecord, UUID> {

    Optional<VisitorRecord> findBySocietyIdAndId(UUID societyId, UUID id);

    /**
     * The visitor log page. All parameters are bound (never null) so PostgreSQL always sees typed
     * parameters: the service passes every status when not filtering by status, an open-ended
     * window when not filtering by time, and {@code restrictFlats = false} when not limiting to
     * {@code flatIds} (which must then still be a non-empty placeholder collection).
     */
    @Query("select v from VisitorRecord v where v.societyId = :societyId "
            + "and v.status in :statuses "
            + "and v.entryAt >= :from and v.entryAt < :to "
            + "and (:restrictFlats = false or v.flatId in :flatIds)")
    Page<VisitorRecord> findLog(@Param("societyId") UUID societyId,
                                @Param("statuses") Collection<VisitorStatus> statuses,
                                @Param("from") OffsetDateTime from,
                                @Param("to") OffsetDateTime to,
                                @Param("restrictFlats") boolean restrictFlats,
                                @Param("flatIds") Collection<UUID> flatIds,
                                Pageable pageable);

    /**
     * Report aggregate (task 31.1; Req 14.1): count of records of one Society whose entry time is
     * in the half-open window {@code [from, to)}, computed in the database.
     */
    @Query("select count(v) from VisitorRecord v where v.societyId = :societyId "
            + "and v.entryAt >= :from and v.entryAt < :to")
    long countByEntryBetween(@Param("societyId") UUID societyId,
                             @Param("from") OffsetDateTime from,
                             @Param("to") OffsetDateTime to);

    /**
     * Retention purge (task 35.1; Req 18.4, 25.5): permanently deletes this Society's EXITED visitor
     * records whose entry time is strictly before {@code cutoff}, returning the number removed. A
     * visitor still INSIDE is operational, not expired, so the status predicate preserves it. The
     * society is named explicitly as defence in depth on top of the armed RLS GUC, so no other
     * society's rows can be reached (Req 1.10).
     */
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("delete from VisitorRecord v where v.societyId = :societyId "
            + "and v.status = com.societix.visitor.api.VisitorStatus.EXITED "
            + "and v.entryAt < :cutoff")
    int deleteExitedEnteredBefore(@Param("societyId") UUID societyId,
                                  @Param("cutoff") OffsetDateTime cutoff);
}
