package com.societix.tenancy.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.sql.Connection;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;

import org.hibernate.Filter;
import org.hibernate.Session;
import org.hibernate.jdbc.Work;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import com.societix.tenancy.api.TenantOwnedEntity;

import jakarta.persistence.EntityManager;

/**
 * Docker-free unit tests for {@link TenantJobScopeImpl}: the background-job tenant scope must arm
 * both isolation layers (Hibernate filter + RLS GUC) for exactly the supplied society, before any
 * job work runs, and must refuse to run at all without a society (Req 1.6, 1.10; task 35.3).
 * Real row-level behaviour is covered by {@code TenantJobScopeIT} (requires Docker).
 */
@DisplayName("TenantJobScopeImpl (background-job tenant scope)")
class TenantJobScopeImplTest {

    private static final UUID SOCIETY_A = UUID.fromString("00000000-0000-0000-0000-0000000000a1");
    private static final UUID SOCIETY_B = UUID.fromString("00000000-0000-0000-0000-0000000000b2");

    private EntityManager entityManager;
    private Session session;
    private Filter filter;
    private Connection connection;
    private Statement statement;
    private List<String> executedSql;
    private TenantJobScopeImpl scope;

    @BeforeEach
    void setUp() throws Exception {
        entityManager = mock(EntityManager.class);
        session = mock(Session.class);
        filter = mock(Filter.class);
        connection = mock(Connection.class);
        statement = mock(Statement.class);
        executedSql = new ArrayList<>();

        when(entityManager.unwrap(Session.class)).thenReturn(session);
        when(session.enableFilter(TenantOwnedEntity.FILTER_NAME)).thenReturn(filter);
        when(connection.createStatement()).thenReturn(statement);
        when(statement.execute(any(String.class))).thenAnswer(i -> {
            executedSql.add(i.getArgument(0));
            return false;
        });
        doAnswer(i -> {
            ((Work) i.getArgument(0)).execute(connection);
            return null;
        }).when(session).doWork(any(Work.class));

        scope = new TenantJobScopeImpl(entityManager);
    }

    @Test
    @DisplayName("arms filter and GUC for exactly the supplied society before the work runs (Req 1.10)")
    void armsBothLayersBeforeWork() throws Exception {
        AtomicBoolean ranAfterArming = new AtomicBoolean();

        String result = scope.callInSociety(SOCIETY_A, () -> {
            ranAfterArming.set(executedSql.size() == 1);
            return "done";
        });

        assertThat(result).isEqualTo("done");
        assertThat(ranAfterArming).as("GUC already set when work starts").isTrue();
        assertThat(executedSql)
                .containsExactly("SET LOCAL app.current_society = '" + SOCIETY_A + "'");
        InOrder order = inOrder(session, filter);
        order.verify(session).enableFilter(TenantOwnedEntity.FILTER_NAME);
        order.verify(filter).setParameter(TenantOwnedEntity.SOCIETY_ID_PARAM, SOCIETY_A);
        order.verify(session).doWork(any(Work.class));
        verify(statement).close();
    }

    @Test
    @DisplayName("each execution is armed with its own society, never a previous one (Req 1.10)")
    void successiveExecutionsAreIndependent() {
        scope.runInSociety(SOCIETY_A, () -> { });
        scope.runInSociety(SOCIETY_B, () -> { });

        assertThat(executedSql).containsExactly(
                "SET LOCAL app.current_society = '" + SOCIETY_A + "'",
                "SET LOCAL app.current_society = '" + SOCIETY_B + "'");
        verify(filter).setParameter(TenantOwnedEntity.SOCIETY_ID_PARAM, SOCIETY_A);
        verify(filter).setParameter(TenantOwnedEntity.SOCIETY_ID_PARAM, SOCIETY_B);
    }

    @Test
    @DisplayName("unresolved society aborts before touching the session; work never runs (Req 1.6)")
    void nullSocietyAbortsWithoutRunningWork() {
        AtomicBoolean ran = new AtomicBoolean();

        assertThatThrownBy(() -> scope.callInSociety(null, () -> {
            ran.set(true);
            return List.of("leaked-row");
        })).isInstanceOf(NullPointerException.class);

        assertThat(ran).isFalse();
        verifyNoInteractions(entityManager, session, filter);
        assertThat(executedSql).isEmpty();
    }

    @Test
    @DisplayName("a failing GUC statement aborts the job: work never runs, no rows returned (Req 1.6)")
    void gucFailureAbortsWork() throws Exception {
        when(statement.execute(any(String.class))).thenThrow(new java.sql.SQLException("boom"));
        AtomicBoolean ran = new AtomicBoolean();

        assertThatThrownBy(() -> scope.callInSociety(SOCIETY_A, () -> {
            ran.set(true);
            return 1;
        })).isInstanceOf(java.sql.SQLException.class);

        assertThat(ran).isFalse();
    }

    @Test
    @DisplayName("work failure propagates so the REQUIRES_NEW transaction rolls back and clears the GUC")
    void workFailurePropagates() {
        IllegalStateException failure = new IllegalStateException("purge failed");

        assertThatThrownBy(() -> scope.callInSociety(SOCIETY_A, () -> {
            throw failure;
        })).isSameAs(failure);
    }

    @Test
    @DisplayName("runs in its own REQUIRES_NEW transaction so SET LOCAL cannot outlive the work (Req 1.10)")
    void runsInRequiresNewTransaction() throws Exception {
        Transactional tx = TenantJobScopeImpl.class
                .getMethod("callInSociety", UUID.class, java.util.function.Supplier.class)
                .getAnnotation(Transactional.class);

        assertThat(tx).isNotNull();
        assertThat(tx.propagation()).isEqualTo(Propagation.REQUIRES_NEW);
    }
}
