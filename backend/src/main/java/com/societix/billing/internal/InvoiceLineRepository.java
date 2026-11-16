package com.societix.billing.internal;

import java.util.List;
import java.util.UUID;

import com.societix.tenancy.api.TenantScopedRepository;

/**
 * Tenant-scoped repository for append-only invoice lines. Exposes no update path; the inherited
 * delete methods must never be called (the database trigger rejects them anyway).
 */
public interface InvoiceLineRepository extends TenantScopedRepository<InvoiceLine, UUID> {

    List<InvoiceLine> findBySocietyIdAndInvoiceIdOrderByLineNoAsc(UUID societyId, UUID invoiceId);
}
