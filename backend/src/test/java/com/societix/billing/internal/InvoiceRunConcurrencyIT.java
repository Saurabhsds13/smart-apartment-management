package com.societix.billing.internal;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Clock;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import javax.sql.DataSource;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.postgresql.ds.PGSimpleDataSource;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.ComponentScan;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.FilterType;
import org.springframework.context.annotation.Import;
import org.springframework.data.jpa.repository.config.EnableJpaRepositories;
import org.springframework.orm.jpa.JpaTransactionManager;
import org.springframework.orm.jpa.LocalContainerEntityManagerFactoryBean;
import org.springframework.orm.jpa.vendor.HibernateJpaVendorAdapter;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.EnableTransactionManagement;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.utility.DockerImageName;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.json.JsonMapper;
import com.societix.audit.internal.DefaultAuditService;
import com.societix.authorization.api.CurrentActor;
import com.societix.authorization.internal.AuthorizationServiceImpl;
import com.societix.billing.api.InvoiceRunResult;
import com.societix.billing.api.InvoiceService;
import com.societix.common.api.ConflictException;
import com.societix.identity.api.MembershipRole;
import com.societix.identity.api.SocietixPrincipal;
import com.societix.resident.api.ResidentAudience;
import com.societix.societyproperty.api.PropertyStructureService;
import com.societix.tenancy.api.TenantContext;
import com.societix.tenancy.api.TenantContextUnresolvedException;
import com.societix.tenancy.api.TenantScopedRepository;
import com.societix.tenancy.internal.RlsGucTenantScope;
import com.societix.tenancy.internal.SocietyFilterActivator;
import com.societix.tenancy.internal.TenantDataSourceConfig;
import com.societix.tenancy.internal.TenantScopedRepositoryImpl;
import com.societix.tenancy.internal.TenantScopingSupport;
import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;

import jakarta.persistence.EntityManagerFactory;

/**
 * Concurrency integration test for simultaneous invoice runs (task 23.7; Req 8.11, BR2,
 * Edge-ConcurrentInvoiceRuns).
 *
 * <h2>What is proven</h2>
 * <ul>
 *   <li><b>Same period, concurrent runs:</b> several threads start
 *       {@link InvoiceService#generateForPeriod} for the SAME (Society, month) at the same instant
 *       (a {@link CyclicBarrier}). Exactly one run succeeds with {@code GENERATED} and one invoice per
 *       flat; every other run is rejected with {@link ConflictException} (mapped to 409 by the global
 *       handler). The database then holds exactly N invoices for the period, no flat billed twice, a
 *       consistent number of invoice lines, and exactly one {@code INVOICE_RUN_COMPLETED} audit
 *       record — the losers leave no trace.</li>
 *   <li><b>Different periods do not block each other:</b> while an external transaction holds the
 *       run lock of period A, a run of period B completes (its lock key differs), and the run of A
 *       only completes once the lock is released. Both periods end up fully billed.</li>
 * </ul>
 *
 * <h2>Production-faithful wiring</h2>
 * The real {@link InvoiceServiceImpl} runs inside a minimal Spring context (manual JPA wiring, as in
 * {@code AuditAtomicityIT}) together with the real tenancy layer ({@link SocietyFilterActivator},
 * {@link RlsGucTenantScope}, {@link TenantDataSourceConfig}), the real {@code SessionCurrentActor}
 * (reads the Spring {@link SecurityContextHolder}), {@link AuthorizationServiceImpl},
 * {@link DefaultAuditService}, and the real property/resident services. Each worker thread
 * establishes its own tenant context and security context, exactly as one HTTP request would, and
 * each call runs in its own transaction (the service method is {@code @Transactional}).
 *
 * <p>As in {@code RlsEnforcementIT}, Flyway and seeding run as the container's privileged user,
 * while the application datasource authenticates as a dedicated {@code NOSUPERUSER NOBYPASSRLS}
 * role, so FORCE ROW LEVEL SECURITY is genuinely enforced on every application statement (the
 * {@code app.current_society} GUC must be bound for the run to see flats and rules and to write
 * invoices).
 *
 * <h2>Local vs CI</h2>
 * {@code @Testcontainers(disabledWithoutDocker = true)}: without a Docker daemon the class is
 * skipped (an honest "not executed", never a fake pass); CI, which provides Docker, runs it.
 */
@Tag("testcontainers")
@Testcontainers(disabledWithoutDocker = true)
class InvoiceRunConcurrencyIT {

    private static final String APP_ROLE = "societix_app";
    private static final String APP_ROLE_PASSWORD = "societix_app_pw";
    private static final String GUC_NAME = "app.current_society";

    /** Per-flat charge of the seeded FIXED_PER_UNIT rule. */
    private static final BigDecimal AMOUNT_PER_FLAT = new BigDecimal("1500.00");

    @Container
    private static final PostgreSQLContainer<?> POSTGRES =
            new PostgreSQLContainer<>(DockerImageName.parse("postgres:16-alpine"))
                    .withDatabaseName("societix_invoice_concurrency_test")
                    .withUsername("societix_owner")
                    .withPassword("societix_owner");

    private static AnnotationConfigApplicationContext context;
    private static InvoiceService invoiceService;
    private static ThreadLocalTenantContext tenantContext;

    @BeforeAll
    static void migrateAndStartContext() throws SQLException {
        Flyway.configure()
                .dataSource(ownerDataSource())
                .locations("classpath:db/migration")
                .baselineOnMigrate(false)
                .validateOnMigrate(true)
                .load()
                .migrate();

        try (Connection owner = ownerDataSource().getConnection();
                Statement st = owner.createStatement()) {
            // Runtime-like role: subject to RLS (not superuser, no BYPASSRLS, not the table owner).
            st.execute("CREATE ROLE " + APP_ROLE + " LOGIN PASSWORD '" + APP_ROLE_PASSWORD + "' "
                    + "NOSUPERUSER NOBYPASSRLS NOCREATEDB NOCREATEROLE");
            st.execute("GRANT USAGE ON SCHEMA public TO " + APP_ROLE);
            st.execute("GRANT SELECT, INSERT, UPDATE, DELETE ON ALL TABLES IN SCHEMA public TO " + APP_ROLE);
            st.execute("GRANT USAGE, SELECT ON ALL SEQUENCES IN SCHEMA public TO " + APP_ROLE);
            // Audit trail is append-only for the runtime role (V3 posture).
            st.execute("REVOKE UPDATE, DELETE ON audit_records FROM " + APP_ROLE);
        }

        context = new AnnotationConfigApplicationContext(InvoiceRunTestConfig.class);
        invoiceService = context.getBean(InvoiceService.class);
        tenantContext = context.getBean(ThreadLocalTenantContext.class);
    }

    @AfterAll
    static void closeContext() {
        if (context != null) {
            context.close();
        }
    }

    // ------------------------------------------------------------------ tests

    /**
     * Concurrent runs of the SAME period: exactly one wins, all others get a conflict, and the
     * database holds exactly one invoice per flat with no duplicates.
     *
     * <p><b>Validates: Requirements 8.11, Edge-ConcurrentInvoiceRuns</b>
     */
    @Test
    void concurrentRunsForTheSamePeriodProduceExactlyOneSetOfInvoices() throws Exception {
        int flatCount = 5;
        int concurrentRuns = 4;
        Seed seed = seedSociety("Concurrent Same Period", flatCount);
        YearMonth period = YearMonth.of(2025, 1);

        CyclicBarrier startLine = new CyclicBarrier(concurrentRuns);
        ExecutorService pool = Executors.newFixedThreadPool(concurrentRuns);
        List<Outcome> outcomes = new ArrayList<>();
        try {
            List<Future<Outcome>> futures = new ArrayList<>();
            for (int i = 0; i < concurrentRuns; i++) {
                futures.add(pool.submit(runAs(seed, period, startLine)));
            }
            for (Future<Outcome> f : futures) {
                outcomes.add(f.get(60, TimeUnit.SECONDS));
            }
        } finally {
            pool.shutdownNow();
        }

        List<InvoiceRunResult> successes = outcomes.stream()
                .filter(o -> o.result() != null).map(Outcome::result).toList();
        List<Throwable> failures = outcomes.stream()
                .filter(o -> o.error() != null).map(Outcome::error).toList();

        assertThat(successes).as("exactly one concurrent run may succeed").hasSize(1);
        InvoiceRunResult winner = successes.get(0);
        assertThat(winner.outcome()).isEqualTo(InvoiceRunResult.Outcome.GENERATED);
        assertThat(winner.invoiceCount()).isEqualTo(flatCount);
        assertThat(winner.flatCount()).isEqualTo(flatCount);
        assertThat(winner.billingPeriod()).isEqualTo(period.toString());

        assertThat(failures)
                .as("every losing run is rejected with a conflict (409), nothing else")
                .hasSize(concurrentRuns - 1)
                .allSatisfy(t -> assertThat(t)
                        .isInstanceOf(ConflictException.class)
                        .hasMessage(InvoiceServiceImpl.ALREADY_EXISTS));

        assertThat(countInvoices(seed.societyId(), period)).isEqualTo(flatCount);
        assertThat(countDistinctInvoicedFlats(seed.societyId(), period))
                .as("no flat is billed twice for the period")
                .isEqualTo(flatCount);
        assertThat(countInvoiceLines(seed.societyId(), period))
                .as("one charge line per invoice (single FIXED_PER_UNIT rule, no discount)")
                .isEqualTo(flatCount);
        assertThat(countAllInvoiceLines(seed.societyId()))
                .as("no orphan lines from a rolled-back run")
                .isEqualTo(flatCount);
        assertThat(sumInvoiceTotals(seed.societyId(), period))
                .isEqualByComparingTo(AMOUNT_PER_FLAT.multiply(BigDecimal.valueOf(flatCount)));
        assertThat(countAudit(seed.societyId(), "INVOICE_RUN_COMPLETED", period.toString()))
                .as("exactly one run-completed audit record; rejected runs leave no trace")
                .isEqualTo(1);
        assertThat(countAudit(seed.societyId(), "INVOICE_GENERATED", null))
                .isEqualTo(flatCount);
    }

    /**
     * Runs of DIFFERENT periods use different lock keys: a run of period B completes while the run
     * lock of period A is held elsewhere, and both periods end up fully billed.
     *
     * <p><b>Validates: Requirements 8.11, Edge-ConcurrentInvoiceRuns</b>
     */
    @Test
    void concurrentRunsForDifferentPeriodsBothSucceedWithoutBlockingEachOther() throws Exception {
        int flatCount = 3;
        Seed seed = seedSociety("Concurrent Different Periods", flatCount);
        YearMonth periodA = YearMonth.of(2025, 2);
        YearMonth periodB = YearMonth.of(2025, 3);

        CyclicBarrier startLine = new CyclicBarrier(2);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try (Connection lockHolder = ownerDataSource().getConnection()) {
            // Hold period A's run lock (same key the service uses) in an open transaction.
            lockHolder.setAutoCommit(false);
            try (PreparedStatement ps = lockHolder.prepareStatement(
                    "SELECT pg_advisory_xact_lock(hashtext('societix.invoice-run'), hashtext(?))")) {
                ps.setString(1, seed.societyId() + "|" + periodA);
                ps.execute();
            }

            Future<Outcome> runA = pool.submit(runAs(seed, periodA, startLine));
            Future<Outcome> runB = pool.submit(runAs(seed, periodB, startLine));

            // B must finish while A's lock is still held: different periods never wait on each other.
            Outcome b = runB.get(60, TimeUnit.SECONDS);
            assertThat(b.error()).as("run of period B must not fail").isNull();
            assertThat(b.result().outcome()).isEqualTo(InvoiceRunResult.Outcome.GENERATED);
            assertThat(b.result().invoiceCount()).isEqualTo(flatCount);
            assertThat(runA.isDone())
                    .as("run of period A is still waiting on its own (held) lock")
                    .isFalse();

            // Release A's lock; A now proceeds and succeeds (the period is not billed yet).
            lockHolder.rollback();
            Outcome a = runA.get(60, TimeUnit.SECONDS);
            assertThat(a.error()).as("run of period A must not fail").isNull();
            assertThat(a.result().outcome()).isEqualTo(InvoiceRunResult.Outcome.GENERATED);
            assertThat(a.result().invoiceCount()).isEqualTo(flatCount);
        } finally {
            pool.shutdownNow();
        }

        for (YearMonth p : List.of(periodA, periodB)) {
            assertThat(countInvoices(seed.societyId(), p)).isEqualTo(flatCount);
            assertThat(countDistinctInvoicedFlats(seed.societyId(), p)).isEqualTo(flatCount);
            assertThat(countInvoiceLines(seed.societyId(), p)).isEqualTo(flatCount);
            assertThat(countAudit(seed.societyId(), "INVOICE_RUN_COMPLETED", p.toString())).isEqualTo(1);
        }
    }

    // ------------------------------------------------------------------ running as an actor

    private record Outcome(InvoiceRunResult result, Throwable error) {
    }

    private record Seed(UUID societyId, UUID userId, String email) {
    }

    /**
     * A task that, on its own worker thread, establishes the tenant and security context exactly
     * as an authenticated request of the accountant would, waits at the start line, and runs the
     * period in its own transaction. Contexts are cleared afterwards (pooled threads).
     */
    private static Callable<Outcome> runAs(Seed seed, YearMonth period, CyclicBarrier startLine) {
        return () -> {
            SocietixPrincipal principal = new SocietixPrincipal(seed.userId(), seed.email(), "Accountant",
                    seed.societyId(), Set.of(MembershipRole.ACCOUNTANT), false);
            SecurityContext security = SecurityContextHolder.createEmptyContext();
            security.setAuthentication(
                    UsernamePasswordAuthenticationToken.authenticated(principal, null, List.of()));
            SecurityContextHolder.setContext(security);
            tenantContext.resolveTo(seed.societyId());
            try {
                startLine.await(30, TimeUnit.SECONDS);
                return new Outcome(invoiceService.generateForPeriod(period), null);
            } catch (ConflictException conflict) {
                return new Outcome(null, conflict);
            } finally {
                tenantContext.clear();
                SecurityContextHolder.clearContext();
            }
        };
    }

    // ------------------------------------------------------------------ seeding (privileged)

    /**
     * Seeds one Society with an ACCOUNTANT user, one building, {@code flatCount} flats and one
     * active FIXED_PER_UNIT charge rule whose single version is in effect from 2024-01-01. Runs as
     * the privileged owner, with the GUC bound for the tenant-owned rows (as RlsEnforcementIT does).
     */
    private static Seed seedSociety(String name, int flatCount) throws SQLException {
        try (Connection owner = ownerDataSource().getConnection()) {
            UUID societyId = insertReturningId(owner,
                    "INSERT INTO societies (name) VALUES (?) RETURNING id", name);
            String email = "accountant+" + UUID.randomUUID() + "@example.com";
            UUID userId = insertReturningId(owner,
                    "INSERT INTO users (email, full_name) VALUES (?, 'Accountant') RETURNING id", email);

            owner.setAutoCommit(false);
            try {
                try (Statement st = owner.createStatement()) {
                    st.execute("SET LOCAL " + GUC_NAME + " = '" + societyId + "'");
                }
                try (PreparedStatement ps = owner.prepareStatement(
                        "INSERT INTO user_society_memberships (user_id, society_id, role) "
                                + "VALUES (?, ?, 'ACCOUNTANT')")) {
                    ps.setObject(1, userId);
                    ps.setObject(2, societyId);
                    ps.executeUpdate();
                }
                UUID buildingId = insertReturningId(owner,
                        "INSERT INTO buildings (society_id, name) VALUES (?, 'Tower A') RETURNING id", societyId);
                try (PreparedStatement ps = owner.prepareStatement(
                        "INSERT INTO flats (society_id, building_id, identifier, floor, area_sq_ft) "
                                + "VALUES (?, ?, ?, 1, 1000.00)")) {
                    for (int i = 1; i <= flatCount; i++) {
                        ps.setObject(1, societyId);
                        ps.setObject(2, buildingId);
                        ps.setString(3, "A-" + (100 + i));
                        ps.addBatch();
                    }
                    ps.executeBatch();
                }
                UUID ruleId = insertReturningId(owner,
                        "INSERT INTO charge_rules (society_id, name, active) VALUES (?, 'Maintenance', true) "
                                + "RETURNING id", societyId);
                try (PreparedStatement ps = owner.prepareStatement(
                        "INSERT INTO charge_rule_versions (society_id, charge_rule_id, computation_type, amount, "
                                + "params, effective_from, created_by_user_id) "
                                + "VALUES (?, ?, 'fixed_per_unit', ?, '{}'::jsonb, DATE '2024-01-01', ?)")) {
                    ps.setObject(1, societyId);
                    ps.setObject(2, ruleId);
                    ps.setBigDecimal(3, AMOUNT_PER_FLAT);
                    ps.setObject(4, userId);
                    ps.executeUpdate();
                }
                owner.commit();
            } catch (SQLException e) {
                owner.rollback();
                throw e;
            }
            return new Seed(societyId, userId, email);
        }
    }

    private static UUID insertReturningId(Connection conn, String sql, Object param) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setObject(1, param);
            try (ResultSet rs = ps.executeQuery()) {
                assertThat(rs.next()).isTrue();
                return rs.getObject(1, UUID.class);
            }
        }
    }

    // ------------------------------------------------------------------ verification queries (privileged)

    private static long countInvoices(UUID societyId, YearMonth period) throws SQLException {
        return queryLong("SELECT count(*) FROM invoices WHERE society_id = ? AND billing_period = ?",
                societyId, period.toString());
    }

    private static long countDistinctInvoicedFlats(UUID societyId, YearMonth period) throws SQLException {
        return queryLong("SELECT count(DISTINCT flat_id) FROM invoices WHERE society_id = ? AND billing_period = ?",
                societyId, period.toString());
    }

    private static long countInvoiceLines(UUID societyId, YearMonth period) throws SQLException {
        return queryLong("SELECT count(*) FROM invoice_lines l JOIN invoices i ON i.id = l.invoice_id "
                + "WHERE i.society_id = ? AND i.billing_period = ?", societyId, period.toString());
    }

    private static long countAllInvoiceLines(UUID societyId) throws SQLException {
        return queryLong("SELECT count(*) FROM invoice_lines WHERE society_id = ?", societyId);
    }

    private static BigDecimal sumInvoiceTotals(UUID societyId, YearMonth period) throws SQLException {
        try (Connection owner = ownerDataSource().getConnection();
                PreparedStatement ps = owner.prepareStatement(
                        "SELECT coalesce(sum(total), 0) FROM invoices WHERE society_id = ? AND billing_period = ?")) {
            ps.setObject(1, societyId);
            ps.setString(2, period.toString());
            try (ResultSet rs = ps.executeQuery()) {
                assertThat(rs.next()).isTrue();
                return rs.getBigDecimal(1);
            }
        }
    }

    private static long countAudit(UUID societyId, String action, String targetId) throws SQLException {
        return targetId == null
                ? queryLong("SELECT count(*) FROM audit_records WHERE society_id = ? AND action = ?",
                        societyId, action)
                : queryLong("SELECT count(*) FROM audit_records WHERE society_id = ? AND action = ? "
                        + "AND target_id = ?", societyId, action, targetId);
    }

    private static long queryLong(String sql, Object... params) throws SQLException {
        try (Connection owner = ownerDataSource().getConnection();
                PreparedStatement ps = owner.prepareStatement(sql)) {
            for (int i = 0; i < params.length; i++) {
                ps.setObject(i + 1, params[i]);
            }
            try (ResultSet rs = ps.executeQuery()) {
                assertThat(rs.next()).isTrue();
                return rs.getLong(1);
            }
        }
    }

    // ------------------------------------------------------------------ datasources

    /** Privileged container user: Flyway, role setup, seeding and verification only. */
    private static DataSource ownerDataSource() {
        PGSimpleDataSource ds = new PGSimpleDataSource();
        ds.setUrl(POSTGRES.getJdbcUrl());
        ds.setUser(POSTGRES.getUsername());
        ds.setPassword(POSTGRES.getPassword());
        return ds;
    }

    // ------------------------------------------------------------------ Spring wiring

    /**
     * Per-thread {@link TenantContext}: stands in for the request-scoped production context, where
     * each request (here: each worker thread) resolves its own Society.
     */
    static final class ThreadLocalTenantContext implements TenantContext {

        private final ThreadLocal<UUID> society = new ThreadLocal<>();

        void resolveTo(UUID societyId) {
            society.set(societyId);
        }

        void clear() {
            society.remove();
        }

        @Override
        public UUID currentSocietyId() {
            UUID id = society.get();
            if (id == null) {
                throw new TenantContextUnresolvedException();
            }
            return id;
        }

        @Override
        public boolean isPlatformAdmin() {
            return false;
        }

        @Override
        public boolean isResolved() {
            return society.get() != null;
        }
    }

    /**
     * Minimal production-like context: real billing, tenancy (filter + RLS GUC + connection reset),
     * authorization, audit, property and resident beans over a Hikari pool authenticated as the
     * runtime-like role. Flyway owns the schema; Hibernate never touches DDL.
     */
    @Configuration
    @EnableTransactionManagement
    @Import({
            TenantDataSourceConfig.class,
            SocietyFilterActivator.class,
            RlsGucTenantScope.class,
            TenantScopingSupport.class,
            DefaultAuditService.class,
            AuthorizationServiceImpl.class,
            InvoiceServiceImpl.class
    })
    @ComponentScan(
            basePackages = {
                    "com.societix.authorization.internal",
                    "com.societix.societyproperty.internal",
                    "com.societix.resident.internal"
            },
            useDefaultFilters = false,
            includeFilters = @ComponentScan.Filter(
                    type = FilterType.ASSIGNABLE_TYPE,
                    classes = {CurrentActor.class, PropertyStructureService.class, ResidentAudience.class}))
    static class InvoiceRunTestConfig {

        private static final String[] ENTITY_PACKAGES = {
                "com.societix.billing.internal",
                "com.societix.audit.internal",
                "com.societix.societyproperty.internal",
                "com.societix.resident.internal",
                "com.societix.tenancy.internal"
        };

        /** Tenant-owned repositories get the scoping base class, as in JpaRepositoriesConfig. */
        @Configuration
        @EnableJpaRepositories(
                basePackages = {
                        "com.societix.billing.internal",
                        "com.societix.societyproperty.internal",
                        "com.societix.resident.internal"
                },
                repositoryBaseClass = TenantScopedRepositoryImpl.class,
                includeFilters = @ComponentScan.Filter(
                        type = FilterType.ASSIGNABLE_TYPE, classes = TenantScopedRepository.class))
        static class TenantScopedRepositories {
        }

        /** Platform-level repositories (audit, societies) use the default base class. */
        @Configuration
        @EnableJpaRepositories(
                basePackages = {"com.societix.audit.internal", "com.societix.tenancy.internal"},
                excludeFilters = @ComponentScan.Filter(
                        type = FilterType.ASSIGNABLE_TYPE, classes = TenantScopedRepository.class))
        static class PlatformRepositories {
        }

        @Bean
        DataSource dataSource() {
            HikariConfig config = new HikariConfig();
            config.setJdbcUrl(POSTGRES.getJdbcUrl());
            config.setUsername(APP_ROLE);
            config.setPassword(APP_ROLE_PASSWORD);
            config.setMaximumPoolSize(10);
            config.setAutoCommit(true);
            return new HikariDataSource(config);
        }

        @Bean
        LocalContainerEntityManagerFactoryBean entityManagerFactory(DataSource dataSource) {
            HibernateJpaVendorAdapter adapter = new HibernateJpaVendorAdapter();
            adapter.setDatabasePlatform("org.hibernate.dialect.PostgreSQLDialect");

            LocalContainerEntityManagerFactoryBean emf = new LocalContainerEntityManagerFactoryBean();
            emf.setDataSource(dataSource);
            emf.setJpaVendorAdapter(adapter);
            emf.setPackagesToScan(ENTITY_PACKAGES);
            emf.getJpaPropertyMap().put("hibernate.hbm2ddl.auto", "none");
            emf.getJpaPropertyMap().put("hibernate.jdbc.time_zone", "UTC");
            emf.getJpaPropertyMap().put("hibernate.physical_naming_strategy",
                    "org.hibernate.boot.model.naming.CamelCaseToUnderscoresNamingStrategy");
            return emf;
        }

        @Bean
        PlatformTransactionManager transactionManager(EntityManagerFactory emf) {
            return new JpaTransactionManager(emf);
        }

        @Bean
        ThreadLocalTenantContext tenantContext() {
            return new ThreadLocalTenantContext();
        }

        @Bean
        ObjectMapper objectMapper() {
            return JsonMapper.builder().findAndAddModules().build();
        }

        @Bean
        Clock clock() {
            return Clock.systemUTC();
        }
    }
}
