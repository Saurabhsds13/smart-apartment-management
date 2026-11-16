package com.societix.payments.internal;

import java.util.Collection;
import java.util.List;
import java.util.UUID;

import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import com.societix.tenancy.api.TenantScopedRepository;

/** Tenant-scoped repository for append-only receipt allocations. */
public interface ReceiptAllocationRepository extends TenantScopedRepository<ReceiptAllocation, UUID> {

    List<ReceiptAllocation> findBySocietyIdAndReceiptIdIn(UUID societyId, Collection<UUID> receiptIds);

    /**
     * Allocated total per invoice for the given invoices. Race-free only while the caller holds the
     * invoices' row locks (see InvoiceSettlementService).
     */
    @Query("select new com.societix.payments.internal.InvoiceAllocatedTotal(a.invoiceId, r.flatId, sum(a.amount))"
            + " from ReceiptAllocation a, Receipt r where a.societyId = :societyId and r.societyId = :societyId"
            + " and r.id = a.receiptId and a.invoiceId in :invoiceIds group by a.invoiceId, r.flatId")
    List<InvoiceAllocatedTotal> sumByInvoice(@Param("societyId") UUID societyId,
            @Param("invoiceIds") Collection<UUID> invoiceIds);

    /** Allocated total per (invoice, paying flat) for all receipts of the given flats. */
    @Query("select new com.societix.payments.internal.InvoiceAllocatedTotal(a.invoiceId, r.flatId, sum(a.amount))"
            + " from ReceiptAllocation a, Receipt r where a.societyId = :societyId and r.societyId = :societyId"
            + " and r.id = a.receiptId and r.flatId in :flatIds group by a.invoiceId, r.flatId")
    List<InvoiceAllocatedTotal> sumByFlat(@Param("societyId") UUID societyId,
            @Param("flatIds") Collection<UUID> flatIds);
}
