package com.societix.payments.internal;

import java.util.UUID;

import com.societix.tenancy.api.TenantScopedRepository;

/** Tenant-scoped repository for append-only credit-creation provenance. */
public interface CreditEntryRepository extends TenantScopedRepository<CreditEntry, UUID> {
}
