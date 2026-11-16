package com.societix.billing.internal;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import com.societix.tenancy.api.TenantScopedRepository;

import jakarta.persistence.LockModeType;

/**
 * Tenant-scoped repository for invoices. Every query names the society explicitly as a third
 * safeguard on top of the Hibernate filter and RLS. {@code billingPeriod} arguments are
 * {@code YYYY-MM} strings (the stored representation).
 */
public interface InvoiceRepository extends TenantScopedRepository<Invoice, UUID> {

    Optional<Invoice> findBySocietyIdAndId(UUID societyId, UUID id);

    List<Invoice> findBySocietyIdAndIdInOrderByBillingPeriodAscIdAsc(UUID societyId, Collection<UUID> ids);

    Page<Invoice> findBySocietyId(UUID societyId, Pageable pageable);

    Page<Invoice> findBySocietyIdAndBillingPeriod(UUID societyId, String billingPeriod, Pageable pageable);

    Page<Invoice> findBySocietyIdAndFlatIdIn(UUID societyId, Collection<UUID> flatIds, Pageable pageable);

    Page<Invoice> findBySocietyIdAndFlatIdInAndBillingPeriod(
            UUID societyId, Collection<UUID> flatIds, String billingPeriod, Pageable pageable);

    /**
     * Collection-status aggregate over all periods (task 24.1; Req 8.12): count and exact sum of
     * invoice totals per (flat, status), computed in the database instead of loading invoices.
     */
    @Query("select new com.societix.billing.internal.FlatInvoiceTotal(i.flatId, i.status, count(i), sum(i.total))"
            + " from Invoice i where i.societyId = :societyId group by i.flatId, i.status")
    List<FlatInvoiceTotal> sumTotalsByFlatAndStatus(@Param("societyId") UUID societyId);

    /** As {@link #sumTotalsByFlatAndStatus(UUID)}, restricted to one {@code YYYY-MM} period. */
    @Query("select new com.societix.billing.internal.FlatInvoiceTotal(i.flatId, i.status, count(i), sum(i.total))"
            + " from Invoice i where i.societyId = :societyId and i.billingPeriod = :billingPeriod"
            + " group by i.flatId, i.status")
    List<FlatInvoiceTotal> sumTotalsByFlatAndStatusForPeriod(
            @Param("societyId") UUID societyId, @Param("billingPeriod") String billingPeriod);

    /** Run-start guard (task 23.3; Req 8.11, BR2): has this period of this Society been billed? */
    boolean existsBySocietyIdAndBillingPeriod(UUID societyId, String billingPeriod);

    /**
     * Serializes invoice runs of ONE (Society, period) (task 23.3; Edge-ConcurrentInvoiceRuns).
     *
     * <p>Takes a transaction-scoped PostgreSQL advisory lock keyed by
     * {@code (hashtext('societix.invoice-run'), hashtext(runKey))}; it is released automatically at
     * commit/rollback. A concurrent run of the same period blocks here until the first commits, then
     * sees its invoices in the guard and is rejected. Runs of other periods or Societies use other
     * keys and never wait on each other (a hash collision only serializes, never rejects). Must be
     * called inside the run's transaction.
     *
     * @param runKey {@code "<societyId>|<YYYY-MM>"}
     * @return always 1
     */
    @Query(value = "SELECT 1 FROM pg_advisory_xact_lock(hashtext('societix.invoice-run'), hashtext(:runKey))",
            nativeQuery = true)
    Integer lockInvoiceRun(@Param("runKey") String runKey);

    /** Row-locks the given invoices of one Society (task 25.1), in a stable order (no deadlocks). */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select i from Invoice i where i.societyId = :societyId and i.id in :ids"
            + " order by i.billingPeriod asc, i.id asc")
    List<Invoice> lockBySocietyIdAndIdIn(@Param("societyId") UUID societyId, @Param("ids") Collection<UUID> ids);

    /** Row-locks a flat's invoices having one of the given status codes, oldest period first. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select i from Invoice i where i.societyId = :societyId and i.flatId = :flatId"
            + " and i.status in :statuses order by i.billingPeriod asc, i.id asc")
    List<Invoice> lockOpenByFlat(@Param("societyId") UUID societyId, @Param("flatId") UUID flatId,
            @Param("statuses") Collection<String> statuses);
}
