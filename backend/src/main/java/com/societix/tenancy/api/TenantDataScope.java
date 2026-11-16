package com.societix.tenancy.api;

/**
 * Arms tenant isolation for the current transaction (ADR-2; Req 1.4, 1.5, 1.6).
 *
 * <p>Domain services call {@link #activate()} at the start of every {@code @Transactional}
 * operation on tenant-owned data. It enables the Hibernate {@code societyFilter} on the session and
 * sets the PostgreSQL {@code app.current_society} GUC used by Row-Level Security, both from the
 * server-derived {@link TenantContext}. Calling it first matters because derived query methods and
 * inserts do not pass through the tenant-scoped repository base class, and RLS denies every row
 * until the GUC is set.
 *
 * @throws TenantContextUnresolvedException if no single owning Society is resolved (anonymous or
 *     platform-scope request); the operation must not proceed (Req 1.6)
 */
public interface TenantDataScope {

    void activate();
}
