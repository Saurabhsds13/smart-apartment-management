package com.societix.tenancy.internal;

import java.util.Objects;
import java.util.UUID;
import java.util.function.Supplier;

import org.hibernate.Filter;
import org.hibernate.Session;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import com.societix.tenancy.api.TenantJobScope;
import com.societix.tenancy.api.TenantOwnedEntity;

import jakarta.persistence.EntityManager;

/**
 * Default {@link TenantJobScope}: arms both tenant-isolation layers for an <em>explicit</em> single
 * Society and runs a unit of work in that scope, for background jobs that have no HTTP request and
 * therefore no request-scoped {@link com.societix.tenancy.api.TenantContext} (ADR-2; Req 1.6, 1.10).
 *
 * <h2>Why this is distinct from {@link SocietyFilterActivator}</h2>
 * {@link SocietyFilterActivator} arms the filter + GUC from the request-scoped
 * {@link com.societix.tenancy.api.TenantContext}, which is populated only from the authenticated
 * session. A scheduled/async worker thread has no such context, so this class takes the owning
 * Society <em>as a parameter</em> (resolved server-side by the job orchestrator, never from client
 * input) and arms the exact same two layers from it:
 * <ul>
 *   <li>the application-layer Hibernate {@value TenantOwnedEntity#FILTER_NAME} filter, with
 *       {@code societyId = the supplied society}, so every tenant-owned select is constrained;</li>
 *   <li>the database-layer {@code app.current_society} GUC, set with {@code SET LOCAL} on the
 *       transaction's own JDBC connection via {@link Session#doWork}, so PostgreSQL Row-Level
 *       Security sees the same society and auto-clears it on commit/rollback (Req 1.10).</li>
 * </ul>
 *
 * <h2>One society per execution, nothing leaks</h2>
 * The work runs inside a {@link Propagation#REQUIRES_NEW} transaction so each
 * {@code (society, category)} execution is armed, committed, and torn down independently: a failure
 * in one society's run does not poison another's, and because {@code SET LOCAL} is transaction
 * scoped the society can never outlive the work on a pooled connection or thread (Req 1.10).
 */
@Component
public class TenantJobScopeImpl implements TenantJobScope {

    private final EntityManager entityManager;

    public TenantJobScopeImpl(EntityManager entityManager) {
        this.entityManager = entityManager;
    }

    @Override
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public <T> T callInSociety(UUID societyId, Supplier<T> work) {
        Objects.requireNonNull(societyId, "societyId must not be null");
        Objects.requireNonNull(work, "work must not be null");
        Session session = entityManager.unwrap(Session.class);
        // Application-layer: constrain every tenant-owned select to exactly this society.
        Filter filter = session.enableFilter(TenantOwnedEntity.FILTER_NAME);
        filter.setParameter(TenantOwnedEntity.SOCIETY_ID_PARAM, societyId);
        // Database-layer: set the RLS GUC on the transaction's own connection (SET LOCAL => the
        // value is transaction-scoped and cleared automatically on commit/rollback, Req 1.10).
        session.doWork(connection -> {
            try (var statement = connection.createStatement()) {
                statement.execute("SET LOCAL app.current_society = '" + societyId + "'");
            }
        });
        return work.get();
    }
}
