package com.societix.facilitybooking.internal;

import static org.assertj.core.api.Assertions.assertThat;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.OffsetDateTime;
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
import com.societix.common.api.ConflictException;
import com.societix.facilitybooking.api.BookableWindow;
import com.societix.facilitybooking.api.BookingInput;
import com.societix.facilitybooking.api.BookingService;
import com.societix.facilitybooking.api.BookingStatus;
import com.societix.facilitybooking.api.BookingView;
import com.societix.identity.api.MembershipRole;
import com.societix.identity.api.SocietixPrincipal;
import com.societix.notification.api.NotificationService;
import com.societix.resident.api.FlatAssociationCheck;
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
 * Concurrency integration test for overlapping booking requests (task 29.4; Req 12.8, 12.7, BR5,
 * ADR-5).
 *
 * <h2>What is proven</h2>
 * <ul>
 *   <li><b>Identical windows, auto policy:</b> several threads request the SAME facility and window
 *       at the same instant (a {@link CyclicBarrier}). Exactly one request is {@code CONFIRMED};
 *       every other request is rejected with {@link ConflictException} (409). The database holds
 *       exactly one window-holding booking and exactly one {@code BOOKING_REQUESTED} audit
 *       record: the losers leave no trace.</li>
 *   <li><b>Overlapping (not identical) windows:</b> six pairwise-overlapping windows (all contain
 *       10:30-11:00 IST) race; still exactly one wins.</li>
 *   <li><b>Staff-approval policy:</b> at most one request is held {@code PENDING} for the window
 *       (a pending booking holds the window, Req 12.8); the others get a conflict.</li>
 *   <li><b>Adjacent windows:</b> back-to-back windows ({@code [)} semantics) requested
 *       concurrently all succeed.</li>
 * </ul>
 * Under a race the service's overlap pre-check can pass for several requests; only the database
 * exclusion constraint {@code ex_bookings_no_overlap} (SQLSTATE 23P01, mapped to 409) then
 * guarantees the outcome, which is why this has to run against real PostgreSQL.
 *
 * <h2>Production-faithful wiring</h2>
 * Same shape as {@code InvoiceRunConcurrencyIT}: the real {@link BookingServiceImpl} in a minimal
 * Spring context with the real tenancy layer, {@code SessionCurrentActor}, authorization, audit,
 * property, resident and notification services, over a Hikari pool authenticated as a
 * {@code NOSUPERUSER NOBYPASSRLS} role so FORCE ROW LEVEL SECURITY is genuinely enforced. Each
 * worker thread establishes its own tenant and security context, as one HTTP request would, and
 * each call runs in its own transaction.
 *
 * <h2>Local vs CI</h2>
 * {@code @Testcontainers(disabledWithoutDocker = true)}: without a Docker daemon the class is
 * skipped (an honest "not executed", never a fake pass); CI, which provides Docker, runs it.
 */
@Tag("testcontainers")
@Testcontainers(disabledWithoutDocker = true)
class BookingConcurrencyIT {

    private static final String APP_ROLE = "societix_app";
    private static final String APP_ROLE_PASSWORD = "societix_app_pw";
    private static final String GUC_NAME = "app.current_society";

    /** 06:00-22:00 IST, 30 days ahead, 30-240 minutes in 30-minute slots (the 6 required keys). */
    private static final String WINDOW_JSON = "{\"openTime\":\"06:00\",\"closeTime\":\"22:00\","
            + "\"maxAdvanceDays\":30,\"minDurationMinutes\":30,\"maxDurationMinutes\":240,\"slotMinutes\":30}";

    @Container
    private static final PostgreSQLContainer<?> POSTGRES =
            new PostgreSQLContainer<>(DockerImageName.parse("postgres:16-alpine"))
                    .withDatabaseName("societix_booking_concurrency_test")
                    .withUsername("societix_owner")
                    .withPassword("societix_owner");

    private static AnnotationConfigApplicationContext context;
    private static BookingService bookingService;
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

        context = new AnnotationConfigApplicationContext(BookingTestConfig.class);
        bookingService = context.getBean(BookingService.class);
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
     * Identical concurrent requests on an auto-confirm facility: exactly one CONFIRMED, every other
     * request a conflict, and exactly one holding row in the database.
     *
     * <p><b>Validates: Requirements 12.8, 12.7</b>
     */
    @Test
    void identicalConcurrentRequestsConfirmExactlyOne() throws Exception {
        int threads = 8;
        Seed seed = seedSociety("Booking Identical", "auto");
        OffsetDateTime start = istDaysAhead(1, "10:00");
        OffsetDateTime end = istDaysAhead(1, "11:00");
        List<Window> windows = new ArrayList<>();
        for (int i = 0; i < threads; i++) {
            windows.add(new Window(start, end));
        }

        List<Outcome> outcomes = race(seed, windows);

        assertSingleWinner(outcomes, BookingStatus.CONFIRMED);
        assertThat(countHolding(seed.facilityId())).as("exactly one window-holding booking").isEqualTo(1);
        assertThat(countBookings(seed.facilityId())).as("losers leave no row behind").isEqualTo(1);
        assertThat(countStatus(seed.facilityId(), "confirmed")).isEqualTo(1);
        assertThat(countAudit(seed.societyId(), BookingServiceImpl.REQUESTED))
                .as("exactly one BOOKING_REQUESTED audit record; rejected requests are not audited")
                .isEqualTo(1);
    }

    /**
     * Pairwise-overlapping (not identical) concurrent windows: still at most one confirmation.
     *
     * <p><b>Validates: Requirements 12.8, 12.7</b>
     */
    @Test
    void overlappingConcurrentRequestsConfirmExactlyOne() throws Exception {
        Seed seed = seedSociety("Booking Overlapping", "auto");
        // Every window contains [10:30, 11:00) IST, so every pair overlaps.
        List<Window> windows = List.of(
                new Window(istDaysAhead(2, "10:00"), istDaysAhead(2, "11:00")),
                new Window(istDaysAhead(2, "10:30"), istDaysAhead(2, "11:30")),
                new Window(istDaysAhead(2, "10:00"), istDaysAhead(2, "12:00")),
                new Window(istDaysAhead(2, "10:30"), istDaysAhead(2, "11:00")),
                new Window(istDaysAhead(2, "09:30"), istDaysAhead(2, "11:00")),
                new Window(istDaysAhead(2, "10:00"), istDaysAhead(2, "11:30")));

        List<Outcome> outcomes = race(seed, windows);

        assertSingleWinner(outcomes, BookingStatus.CONFIRMED);
        assertThat(countHolding(seed.facilityId())).isEqualTo(1);
        assertThat(countBookings(seed.facilityId())).isEqualTo(1);
        assertThat(countAudit(seed.societyId(), BookingServiceImpl.REQUESTED)).isEqualTo(1);
    }

    /**
     * Staff-approval facility: a pending booking holds the window, so at most one of the
     * concurrent requests is held pending and the others get a conflict.
     *
     * <p><b>Validates: Requirements 12.8, 12.3</b>
     */
    @Test
    void concurrentRequestsOnStaffApprovalFacilityHoldAtMostOnePending() throws Exception {
        int threads = 6;
        Seed seed = seedSociety("Booking Staff Approval", "staff_approval");
        OffsetDateTime start = istDaysAhead(3, "18:00");
        OffsetDateTime end = istDaysAhead(3, "20:00");
        List<Window> windows = new ArrayList<>();
        for (int i = 0; i < threads; i++) {
            windows.add(new Window(start, end));
        }

        List<Outcome> outcomes = race(seed, windows);

        assertSingleWinner(outcomes, BookingStatus.PENDING);
        assertThat(countHolding(seed.facilityId())).isEqualTo(1);
        assertThat(countStatus(seed.facilityId(), "pending")).isEqualTo(1);
        assertThat(countStatus(seed.facilityId(), "confirmed"))
                .as("a pending window is never treated as confirmed").isZero();
    }

    /**
     * Back-to-back windows requested concurrently do not conflict ({@code [)} semantics): all
     * succeed.
     *
     * <p><b>Validates: Requirements 12.8, 12.7</b>
     */
    @Test
    void adjacentConcurrentRequestsAllSucceed() throws Exception {
        Seed seed = seedSociety("Booking Adjacent", "auto");
        List<Window> windows = new ArrayList<>();
        LocalTime t = LocalTime.of(8, 0);
        for (int i = 0; i < 6; i++) {
            windows.add(new Window(istDaysAhead(4, t.toString()), istDaysAhead(4, t.plusMinutes(60).toString())));
            t = t.plusMinutes(60);
        }

        List<Outcome> outcomes = race(seed, windows);

        assertThat(outcomes).allSatisfy(o -> {
            assertThat(o.error()).as("adjacent windows never conflict").isNull();
            assertThat(o.view().status()).isEqualTo(BookingStatus.CONFIRMED);
        });
        assertThat(countHolding(seed.facilityId())).isEqualTo(windows.size());
        assertThat(countAudit(seed.societyId(), BookingServiceImpl.REQUESTED)).isEqualTo(windows.size());
    }

    // ------------------------------------------------------------------ racing

    private record Window(OffsetDateTime start, OffsetDateTime end) {
    }

    private record Outcome(BookingView view, Throwable error) {
    }

    private record Seed(UUID societyId, UUID userId, String email, UUID flatId, UUID facilityId) {
    }

    /** {@code HH:mm} IST on today's IST date plus {@code days} (always in the future for days >= 1). */
    private static OffsetDateTime istDaysAhead(int days, String hhmm) {
        return LocalDate.now(BookableWindow.ZONE).plusDays(days)
                .atTime(LocalTime.parse(hhmm)).atZone(BookableWindow.ZONE).toOffsetDateTime();
    }

    /** Starts one request per window on its own thread, all released at the same instant. */
    private static List<Outcome> race(Seed seed, List<Window> windows) throws Exception {
        CyclicBarrier startLine = new CyclicBarrier(windows.size());
        ExecutorService pool = Executors.newFixedThreadPool(windows.size());
        List<Outcome> outcomes = new ArrayList<>();
        try {
            List<Future<Outcome>> futures = new ArrayList<>();
            for (Window w : windows) {
                futures.add(pool.submit(requestAs(seed, w, startLine)));
            }
            for (Future<Outcome> f : futures) {
                outcomes.add(f.get(60, TimeUnit.SECONDS));
            }
        } finally {
            pool.shutdownNow();
        }
        return outcomes;
    }

    private static void assertSingleWinner(List<Outcome> outcomes, BookingStatus expected) {
        List<BookingView> successes = outcomes.stream().filter(o -> o.view() != null).map(Outcome::view).toList();
        List<Throwable> failures = outcomes.stream().filter(o -> o.error() != null).map(Outcome::error).toList();

        assertThat(successes).as("exactly one concurrent overlapping request may hold the window").hasSize(1);
        assertThat(successes.get(0).status()).isEqualTo(expected);
        assertThat(failures)
                .as("every losing request is rejected with a conflict (409), nothing else")
                .hasSize(outcomes.size() - 1)
                .allSatisfy(t -> assertThat(t)
                        .isInstanceOf(ConflictException.class)
                        .hasMessage(BookingServiceImpl.OVERLAP));
    }

    /**
     * A task that, on its own worker thread, establishes the tenant and security context exactly
     * as an authenticated request of the resident (Owner) would, waits at the start line, and
     * requests the window in its own transaction. Contexts are cleared afterwards (pooled threads).
     * Anything other than a conflict propagates and fails the test.
     */
    private static Callable<Outcome> requestAs(Seed seed, Window w, CyclicBarrier startLine) {
        return () -> {
            SocietixPrincipal principal = new SocietixPrincipal(seed.userId(), seed.email(), "Resident",
                    seed.societyId(), Set.of(MembershipRole.OWNER), false);
            SecurityContext security = SecurityContextHolder.createEmptyContext();
            security.setAuthentication(
                    UsernamePasswordAuthenticationToken.authenticated(principal, null, List.of()));
            SecurityContextHolder.setContext(security);
            tenantContext.resolveTo(seed.societyId());
            try {
                startLine.await(30, TimeUnit.SECONDS);
                return new Outcome(bookingService.request(
                        new BookingInput(seed.facilityId(), seed.flatId(), w.start(), w.end(), 2)), null);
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
     * Seeds one Society with an OWNER user holding an active owner association to one flat, and
     * one active facility with the given approval policy. Runs as the privileged owner, with the
     * GUC bound for the tenant-owned rows (as RlsEnforcementIT does).
     */
    private static Seed seedSociety(String name, String approvalPolicy) throws SQLException {
        try (Connection owner = ownerDataSource().getConnection()) {
            UUID societyId = insertReturningId(owner,
                    "INSERT INTO societies (name) VALUES (?) RETURNING id", name);
            String email = "resident+" + UUID.randomUUID() + "@example.com";
            UUID userId = insertReturningId(owner,
                    "INSERT INTO users (email, full_name) VALUES (?, 'Resident') RETURNING id", email);

            owner.setAutoCommit(false);
            try {
                try (Statement st = owner.createStatement()) {
                    st.execute("SET LOCAL " + GUC_NAME + " = '" + societyId + "'");
                }
                try (PreparedStatement ps = owner.prepareStatement(
                        "INSERT INTO user_society_memberships (user_id, society_id, role) VALUES (?, ?, 'OWNER')")) {
                    ps.setObject(1, userId);
                    ps.setObject(2, societyId);
                    ps.executeUpdate();
                }
                UUID buildingId = insertReturningId(owner,
                        "INSERT INTO buildings (society_id, name) VALUES (?, 'Tower A') RETURNING id", societyId);
                UUID flatId;
                try (PreparedStatement ps = owner.prepareStatement(
                        "INSERT INTO flats (society_id, building_id, identifier, floor, area_sq_ft) "
                                + "VALUES (?, ?, 'A-101', 1, 1000.00) RETURNING id")) {
                    ps.setObject(1, societyId);
                    ps.setObject(2, buildingId);
                    flatId = singleId(ps);
                }
                try (PreparedStatement ps = owner.prepareStatement(
                        "INSERT INTO resident_associations (society_id, flat_id, user_id, relation) "
                                + "VALUES (?, ?, ?, 'owner')")) {
                    ps.setObject(1, societyId);
                    ps.setObject(2, flatId);
                    ps.setObject(3, userId);
                    ps.executeUpdate();
                }
                UUID facilityId;
                try (PreparedStatement ps = owner.prepareStatement(
                        "INSERT INTO facilities (society_id, name, approval_policy, capacity, bookable_window) "
                                + "VALUES (?, 'Clubhouse', ?, 20, ?::jsonb) RETURNING id")) {
                    ps.setObject(1, societyId);
                    ps.setString(2, approvalPolicy);
                    ps.setString(3, WINDOW_JSON);
                    facilityId = singleId(ps);
                }
                owner.commit();
                return new Seed(societyId, userId, email, flatId, facilityId);
            } catch (SQLException e) {
                owner.rollback();
                throw e;
            }
        }
    }

    private static UUID insertReturningId(Connection conn, String sql, Object param) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setObject(1, param);
            return singleId(ps);
        }
    }

    private static UUID singleId(PreparedStatement ps) throws SQLException {
        try (ResultSet rs = ps.executeQuery()) {
            assertThat(rs.next()).isTrue();
            return rs.getObject(1, UUID.class);
        }
    }

    // ------------------------------------------------------------------ verification queries (privileged)

    private static long countHolding(UUID facilityId) throws SQLException {
        return queryLong("SELECT count(*) FROM bookings WHERE facility_id = ? AND status IN ('pending', 'confirmed')",
                facilityId);
    }

    private static long countBookings(UUID facilityId) throws SQLException {
        return queryLong("SELECT count(*) FROM bookings WHERE facility_id = ?", facilityId);
    }

    private static long countStatus(UUID facilityId, String status) throws SQLException {
        return queryLong("SELECT count(*) FROM bookings WHERE facility_id = ? AND status = ?", facilityId, status);
    }

    private static long countAudit(UUID societyId, String action) throws SQLException {
        return queryLong("SELECT count(*) FROM audit_records WHERE society_id = ? AND action = ?", societyId, action);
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

    /** Per-thread {@link TenantContext}: each worker thread resolves its own Society, like a request. */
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
     * Minimal production-like context: real booking, tenancy (filter + RLS GUC + connection reset),
     * authorization, audit, property, resident and notification beans over a Hikari pool
     * authenticated as the runtime-like role. Flyway owns the schema; Hibernate never touches DDL.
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
            BookingServiceImpl.class
    })
    @ComponentScan(
            basePackages = {
                    "com.societix.authorization.internal",
                    "com.societix.societyproperty.internal",
                    "com.societix.resident.internal",
                    "com.societix.notification.internal"
            },
            useDefaultFilters = false,
            includeFilters = @ComponentScan.Filter(
                    type = FilterType.ASSIGNABLE_TYPE,
                    classes = {CurrentActor.class, PropertyStructureService.class, ResidentAudience.class,
                            FlatAssociationCheck.class, NotificationService.class}))
    static class BookingTestConfig {

        private static final String[] ENTITY_PACKAGES = {
                "com.societix.facilitybooking.internal",
                "com.societix.notification.internal",
                "com.societix.audit.internal",
                "com.societix.societyproperty.internal",
                "com.societix.resident.internal",
                "com.societix.tenancy.internal"
        };

        /** Tenant-owned repositories get the scoping base class, as in JpaRepositoriesConfig. */
        @Configuration
        @EnableJpaRepositories(
                basePackages = {
                        "com.societix.facilitybooking.internal",
                        "com.societix.notification.internal",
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
            config.setMaximumPoolSize(12);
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
