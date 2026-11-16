package com.societix.payments.internal;

import java.time.OffsetDateTime;
import java.util.Collection;
import java.util.List;
import java.util.UUID;

import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import com.societix.tenancy.api.TenantScopedRepository;

/**
 * Tenant-scoped repository for the append-only {@link PaymentLedgerEntry} journal (task 25.3). Every
 * query names the society explicitly. The chronological read orders by {@code created_at} then
 * {@code id} (a UUIDv7 is time-ordered), so entries written in the same instant keep a stable,
 * insertion-aligned order — the flat's statement.
 */
public interface PaymentLedgerEntryRepository extends TenantScopedRepository<PaymentLedgerEntry, UUID> {

    /**
     * A flat's ledger within a time window, oldest first (the chronological statement, Req 9.7).
     * Ordered by the gap-free insertion {@code seq} so entries written in the same instant keep a
     * stable, insertion-aligned order ({@code created_at} alone cannot break same-transaction ties).
     */
    List<PaymentLedgerEntry> findBySocietyIdAndFlatIdInAndCreatedAtBetweenOrderBySeqAsc(
            UUID societyId, Collection<UUID> flatIds, OffsetDateTime from, OffsetDateTime to);

    /**
     * Signed adjustment total per invoice for the given invoices (positive adjustments reduce
     * outstanding, Req 9.8). Race-free only while the caller holds the invoices' row locks.
     */
    @Query("select new com.societix.payments.internal.InvoiceCreditTotal(e.invoiceId, sum(e.amount))"
            + " from PaymentLedgerEntry e where e.societyId = :societyId and e.entryType = "
            + "com.societix.payments.internal.LedgerEntryType.ADJUSTMENT and e.invoiceId in :invoiceIds"
            + " group by e.invoiceId")
    List<InvoiceCreditTotal> sumAdjustmentsByInvoice(@Param("societyId") UUID societyId,
            @Param("invoiceIds") Collection<UUID> invoiceIds);

    /** Signed adjustment total per invoice across all of a Society's invoice-scoped adjustments. */
    @Query("select new com.societix.payments.internal.InvoiceCreditTotal(e.invoiceId, sum(e.amount))"
            + " from PaymentLedgerEntry e where e.societyId = :societyId and e.entryType = "
            + "com.societix.payments.internal.LedgerEntryType.ADJUSTMENT and e.invoiceId is not null"
            + " group by e.invoiceId")
    List<InvoiceCreditTotal> sumAllAdjustmentsByInvoice(@Param("societyId") UUID societyId);
}
