package com.societix.tenancy.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.test.autoconfigure.jdbc.AutoConfigureTestDatabase;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.context.annotation.ComponentScan.Filter;
import org.springframework.context.annotation.FilterType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.utility.DockerImageName;

import com.societix.tenancy.api.TenantJobScope;
import com.societix.tenancy.api.TenantOwnedEntity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EntityManager;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/**
 * Tenant isolation for background jobs run through the real {@link TenantJobScopeImpl} against a
 * live PostgreSQL (task 35.3; Req 1.6, 1.10). A per-society job reads and writes only its own
 * society's rows, the GUC is cleared once the work returns, and an unresolved (null) society aborts
 * with zero rows. The probe table has no RLS policy, so the Hibernate {@code societyFilter} armed by
 * the scope is the sole constraint; the GUC is asserted directly via {@code current_setting}.
 *
 * <p>Skipped (never a fake pass) where Docker is unavailable; runs in CI.
 */
@DataJpaTest(
        includeFilters =
                @Filter(
                        type = FilterType.ASSIGNABLE_TYPE,
                        classes = {
                            TenantJobScopeIT.JobProbe.class,
                            TenantJobScopeIT.JobScopeTestConfig.class,
                            TenantJobScopeImpl.class
                        }))
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Tag("testcontainers")
@Testcontainers(disabledWithoutDocker = true)
@Transactional(propagation = Propagation.NOT_SUPPORTED)
class TenantJobScopeIT {

    @Container
    private static final PostgreSQLContainer<?> POSTGRES =
            new PostgreSQLContainer<>(DockerImageName.parse("postgres:16-alpine"))
                    .withDatabaseName("societix_job_scope_test")
                    .withUsername("societix")
                    .withPassword("societix");

    @DynamicPropertySource
    static void datasourceProperties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
        registry.add("spring.flyway.enabled", () -> "false");
        registry.add("spring.jpa.hibernate.ddl-auto", () -> "create-drop");
    }

    private static final UUID SOCIETY_A = UUID.fromString("00000000-0000-0000-0000-00000000000a");
    private static final UUID SOCIETY_B = UUID.fromString("00000000-0000-0000-0000-00000000000b");

    @Autowired private TenantJobScope jobScope;
    @Autowired private EntityManager entityManager;
    @Autowired private JdbcTemplate jdbc;

    @BeforeEach
    void seed() {
        jdbc.update("DELETE FROM job_probe");
        insert(SOCIETY_A, "a-1");
        insert(SOCIETY_A, "a-2");
        insert(SOCIETY_B, "b-1");
    }

    private void insert(UUID societyId, String label) {
        jdbc.update("INSERT INTO job_probe (id, society_id, label) VALUES (?, ?, ?)",
                UUID.randomUUID(), societyId, label);
    }

    @SuppressWarnings("unchecked")
    private List<JobProbe> readAll() {
        return entityManager.createQuery("select p from JobProbe p").getResultList();
    }

    @Test
    @DisplayName("a job scoped to society A reads only A's rows, never B's (Req 1.10)")
    void jobReadsOnlyItsOwnSocietyRows() {
        List<JobProbe> seen = jobScope.callInSociety(SOCIETY_A, this::readAll);

        assertThat(seen).hasSize(2).allMatch(p -> p.getSocietyId().equals(SOCIETY_A));
        List<JobProbe> seenB = jobScope.callInSociety(SOCIETY_B, this::readAll);
        assertThat(seenB).hasSize(1).allMatch(p -> p.getSocietyId().equals(SOCIETY_B));
    }

    @Test
    @DisplayName("a job scoped to society A deletes only A's rows; B's survive (Req 1.10)")
    void jobWritesOnlyItsOwnSocietyRows() {
        jobScope.runInSociety(SOCIETY_A, () -> {
            readAll().forEach(entityManager::remove);
        });

        assertThat(count(SOCIETY_A)).isZero();
        assertThat(count(SOCIETY_B)).isEqualTo(1);
    }

    @Test
    @DisplayName("the GUC is set to the job's society inside the work and cleared afterwards (Req 1.10)")
    void gucIsScopedToTheWorkTransaction() {
        String inside = jobScope.callInSociety(SOCIETY_A, () -> jdbc.queryForObject(
                "SELECT current_setting('app.current_society', true)", String.class));

        assertThat(inside).isEqualTo(SOCIETY_A.toString());
        String after = jdbc.queryForObject(
                "SELECT current_setting('app.current_society', true)", String.class);
        assertThat(after).as("SET LOCAL must not outlive the transaction").isNullOrEmpty();
    }

    @Test
    @DisplayName("an unresolved society aborts the job and returns zero rows (Req 1.6)")
    void unresolvedSocietyAbortsWithZeroRows() {
        assertThatThrownBy(() -> jobScope.callInSociety(null, this::readAll))
                .isInstanceOf(NullPointerException.class);
    }

    private int count(UUID societyId) {
        return jdbc.queryForObject(
                "SELECT count(*) FROM job_probe WHERE society_id = ?", Integer.class, societyId);
    }

    @SpringBootApplication
    static class JobScopeTestConfig {
    }

    @Entity(name = "JobProbe")
    @Table(name = "job_probe")
    static class JobProbe extends TenantOwnedEntity {

        @Id
        @GeneratedValue(strategy = jakarta.persistence.GenerationType.UUID)
        @Column(name = "id")
        private UUID id;

        @Column(name = "label")
        private String label;

        protected JobProbe() {
            // for JPA
        }

        UUID getId() {
            return id;
        }

        String getLabel() {
            return label;
        }
    }
}
