package com.societix.tenancy.api;

import java.util.UUID;
import java.util.function.Supplier;

/**
 * Programmatic single-society tenant scope for <strong>background jobs</strong> (ADR-2;
 * Req 1.6, 1.10; design "Background Processing and Scheduled Jobs").
 *
 * <p>Unlike a web request — where {@link TenantContext} is populated from the authenticated session
 * by the servlet filter and {@link TenantDataScope#activate()} arms isolation from it — a scheduled
 * or asynchronous job runs on a thread with no HTTP request and therefore no resolved
 * {@link TenantContext}. A retention job (or any other tenant-scoped background task) must still run
 * against <em>exactly one explicit Society</em> and have both isolation layers armed: the Hibernate
 * {@code societyFilter} and the PostgreSQL {@code app.current_society} GUC used by Row-Level
 * Security.
 *
 * <p>This SPI is that primitive. {@link #callInSociety(UUID, Supplier)} runs the supplied work with
 * both layers armed for the given, server-chosen Society and nothing else: inside the work, every
 * tenant-owned read and write is constrained to that society exactly as in a request scoped to it,
 * and no other society's rows are reachable (Req 1.10). The society is supplied explicitly by the
 * job orchestrator (resolved from the platform society registry), never from client input, so there
 * is no widening surface.
 *
 * <p>Implementations arm the scope for the duration of a single transaction, iterate one society per
 * execution, and leave no tenant state behind on the worker thread after the work returns or throws.
 */
public interface TenantJobScope {

    /**
     * Runs {@code work} with tenant isolation armed for exactly {@code societyId}, returning its
     * result. Both the application-layer Hibernate filter and the database-layer RLS GUC are set to
     * {@code societyId} before {@code work} runs, so every tenant-owned data access inside is scoped
     * to that one society (Req 1.10).
     *
     * @param societyId the single owning Society this job execution operates on (server-derived,
     *     never {@code null})
     * @param work      the tenant-scoped unit of work
     * @param <T>       the work's result type
     * @return the value produced by {@code work}
     */
    <T> T callInSociety(UUID societyId, Supplier<T> work);

    /**
     * Convenience overload for work with no return value.
     *
     * @param societyId the single owning Society this job execution operates on (never {@code null})
     * @param work      the tenant-scoped unit of work
     */
    default void runInSociety(UUID societyId, Runnable work) {
        callInSociety(societyId, () -> {
            work.run();
            return null;
        });
    }
}
