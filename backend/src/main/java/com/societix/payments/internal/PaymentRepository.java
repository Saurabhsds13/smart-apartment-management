package com.societix.payments.internal;

import java.util.Collection;
import java.util.List;
import java.util.UUID;

import com.societix.tenancy.api.TenantScopedRepository;

/** Tenant-scoped repository for the payment (method) rows of receipts. */
public interface PaymentRepository extends TenantScopedRepository<Payment, UUID> {

    List<Payment> findBySocietyIdAndReceiptIdIn(UUID societyId, Collection<UUID> receiptIds);
}
