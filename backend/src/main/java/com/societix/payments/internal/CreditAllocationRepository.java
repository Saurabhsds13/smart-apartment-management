package com.societix.payments.internal;

import java.util.Collection;
import java.util.List;
import java.util.UUID;

import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import com.societix.tenancy.api.TenantScopedRepository;

/**
 * Tenant-scoped repository for append-only credit allocations. Unlike receipt allocations a credit
 * allocation has no paying receipt, so these sums are keyed by invoice only; the caller maps an
 * invoice to its flat through billing's {@code InvoiceSettlementService} (payments never touches a
 * billing entity).
 */
public interface CreditAllocationRepository extends TenantScopedRepository<CreditAllocation, UUID> {

    List<CreditAllocation> findBySocietyIdAndAccountCreditIdIn(UUID societyId, Collection<UUID> accountCreditIds);

    /**
     * Allocated credit total per invoice for the given invoices. Race-free only while the caller
     * holds the invoices' row locks (see InvoiceSettlementService).
     */
    @Query("select new com.societix.payments.internal.InvoiceCreditTotal(a.invoiceId, sum(a.amount))"
            + " from CreditAllocation a where a.societyId = :societyId and a.invoiceId in :invoiceIds"
            + " group by a.invoiceId")
    List<InvoiceCreditTotal> sumByInvoice(@Param("societyId") UUID societyId,
            @Param("invoiceIds") Collection<UUID> invoiceIds);

    /** Allocated credit total per invoice across all of a Society's credit allocations. */
    @Query("select new com.societix.payments.internal.InvoiceCreditTotal(a.invoiceId, sum(a.amount))"
            + " from CreditAllocation a where a.societyId = :societyId group by a.invoiceId")
    List<InvoiceCreditTotal> sumAllByInvoice(@Param("societyId") UUID societyId);
}
