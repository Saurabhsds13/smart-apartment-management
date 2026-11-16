package com.societix.facilitybooking.internal;

import java.time.OffsetDateTime;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import com.societix.facilitybooking.api.BookingStatus;
import com.societix.tenancy.api.TenantScopedRepository;

/**
 * Tenant-scoped repository for bookings; every query names the society explicitly. All query
 * parameters are always bound (never null) so PostgreSQL sees typed parameters; "no filter" is
 * expressed with a boolean flag plus a placeholder value.
 */
public interface BookingRepository extends TenantScopedRepository<Booking, UUID> {

    Optional<Booking> findBySocietyIdAndId(UUID societyId, UUID id);

    /**
     * Overlap pre-check (Req 12.7): whether another booking of the facility in one of
     * {@code holding} overlaps the half-open window {@code [start, end)}. The exclusion constraint
     * ex_bookings_no_overlap remains the authority under concurrency (Req 12.8).
     */
    @Query("select count(b) > 0 from Booking b where b.societyId = :societyId "
            + "and b.facilityId = :facilityId and b.status in :holding "
            + "and b.startAt < :end and b.endAt > :start and b.id <> :excludeId")
    boolean existsOverlap(@Param("societyId") UUID societyId,
                          @Param("facilityId") UUID facilityId,
                          @Param("holding") Collection<BookingStatus> holding,
                          @Param("start") OffsetDateTime start,
                          @Param("end") OffsetDateTime end,
                          @Param("excludeId") UUID excludeId);

    /** Window-holding bookings of a facility overlapping {@code [from, to)}, by start. */
    @Query("select b from Booking b where b.societyId = :societyId and b.facilityId = :facilityId "
            + "and b.status in :holding and b.startAt < :to and b.endAt > :from "
            + "order by b.startAt asc, b.id asc")
    List<Booking> findHolding(@Param("societyId") UUID societyId,
                              @Param("facilityId") UUID facilityId,
                              @Param("holding") Collection<BookingStatus> holding,
                              @Param("from") OffsetDateTime from,
                              @Param("to") OffsetDateTime to);

    /**
     * The booking list page. {@code restrictFacility = false} ignores {@code facilityId};
     * {@code restrictOwn = false} ignores {@code flatIds}/{@code userId}, otherwise only bookings
     * of {@code flatIds} or requested by {@code userId} match ({@code flatIds} must be non-empty,
     * a placeholder when needed).
     */
    @Query("select b from Booking b where b.societyId = :societyId "
            + "and b.status in :statuses "
            + "and b.startAt < :to and b.endAt > :from "
            + "and (:restrictFacility = false or b.facilityId = :facilityId) "
            + "and (:restrictOwn = false or b.flatId in :flatIds or b.requestedByUserId = :userId)")
    Page<Booking> findPage(@Param("societyId") UUID societyId,
                           @Param("statuses") Collection<BookingStatus> statuses,
                           @Param("from") OffsetDateTime from,
                           @Param("to") OffsetDateTime to,
                           @Param("restrictFacility") boolean restrictFacility,
                           @Param("facilityId") UUID facilityId,
                           @Param("restrictOwn") boolean restrictOwn,
                           @Param("flatIds") Collection<UUID> flatIds,
                           @Param("userId") UUID userId,
                           Pageable pageable);

    /**
     * Report aggregate (task 31.1; Req 14.1): count of bookings per status for one Society whose
     * start time is in the half-open window {@code [from, to)}, computed in the database. Statuses
     * with no bookings are simply absent from the result; the caller fills them with zero.
     */
    @Query("select b.status as status, count(b) as total from Booking b "
            + "where b.societyId = :societyId and b.startAt >= :from and b.startAt < :to "
            + "group by b.status")
    List<StatusCount> countByStatusBetween(@Param("societyId") UUID societyId,
                                           @Param("from") OffsetDateTime from,
                                           @Param("to") OffsetDateTime to);

    /** Projection for the {@link #countByStatusBetween(UUID, OffsetDateTime, OffsetDateTime)} aggregate. */
    interface StatusCount {
        BookingStatus getStatus();

        long getTotal();
    }
}
