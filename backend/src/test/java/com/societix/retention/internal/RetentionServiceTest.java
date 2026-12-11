package com.societix.retention.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;

import java.time.Clock;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.societix.filestorage.api.FileStorageRetention;
import com.societix.notification.api.NotificationRetention;
import com.societix.retention.api.RetentionCategory;
import com.societix.retention.api.RetentionJobRunView;
import com.societix.retention.api.RetentionJobStatus;
import com.societix.tenancy.api.SocietyDirectory;
import com.societix.tenancy.api.SocietySummary;
import com.societix.tenancy.api.TenantJobScope;
import com.societix.visitor.api.VisitorRetention;

/**
 * Behavioural tests for {@link DefaultRetentionService} (task 35.1; Req 1.10, 18.4, 20.3, 20.5,
 * 25.5, BR14), driving the real service, policy resolver, run recorder and category dispatcher over
 * stateful in-memory repositories and fake owning-module purge SPIs — no database, no Spring.
 *
 * <p>The fakes model the two invariants the requirement hinges on:
 * <ul>
 *   <li>the {@link TenantJobScope} fake records which society is armed and refuses to run a purge
 *       unless one is armed, so a test can assert that a purge only ever ran scoped to the right
 *       society (Req 1.10);</li>
 *   <li>each fake SPI stores rows per society and purges <em>only the society it is told</em>, so a
 *       cross-society leak would show up as the other society's rows disappearing.</li>
 * </ul>
 */
@DisplayName("Retention service")
class RetentionServiceTest {

    private static final UUID SOCIETY_A = UUID.fromString("00000000-0000-0000-0000-0000000000a1");
    private static final UUID SOCIETY_B = UUID.fromString("00000000-0000-0000-0000-0000000000b2");

    private static final Instant NOW = Instant.parse("2025-06-15T03:30:00Z");

    private FakeTenantJobScope jobScope;
    private FakeVisitorRetention visitor;
    private FakeNotificationRetention notification;
    private FakeFileStorageRetention files;
    private PolicyStore policies;
    private RunStore runs;
    private DefaultRetentionService service;

    @BeforeEach
    void setUp() {
        jobScope = new FakeTenantJobScope();
        visitor = new FakeVisitorRetention();
        notification = new FakeNotificationRetention();
        files = new FakeFileStorageRetention();
        policies = new PolicyStore();
        runs = new RunStore();

        // Seed the V23 platform-default rows (the approved RD4 defaults) as the migration would.
        policies.seedDefault(RetentionCategory.AUDIT_SECURITY, 360);
        policies.seedDefault(RetentionCategory.VISITOR, 90);
        policies.seedDefault(RetentionCategory.NOTIFICATION, 360);
        policies.seedDefault(RetentionCategory.TEMP_UPLOAD, 30);

        SocietyDirectory societies = mock(SocietyDirectory.class);
        lenient().when(societies.findActiveSocietyIds()).thenReturn(List.of(SOCIETY_A, SOCIETY_B));
        lenient().when(societies.findById(any()))
                .thenAnswer(i -> Optional.of(new SocietySummary(i.getArgument(0), "S", true)));

        RetentionPolicyResolver resolver = new RetentionPolicyResolver(policies.repository());
        RetentionJobRunRecorder recorder = new RetentionJobRunRecorder(runs.repository());
        CategoryPurgeRegistry registry = new CategoryPurgeRegistry(
                new SingletonProvider<>(visitor), new SingletonProvider<>(notification),
                new SingletonProvider<>(files));
        Clock clock = Clock.fixed(NOW, ZoneOffset.UTC);

        service = new DefaultRetentionService(societies, jobScope, resolver, recorder, registry, clock);
    }

    @Test
    @DisplayName("seeded platform defaults match the approved RD4 values (12mo/90d/12mo/30d)")
    void defaultsMatchApprovedValues() {
        assertThat(RetentionCategory.AUDIT_SECURITY.defaultRetentionDays()).isEqualTo(360);
        assertThat(RetentionCategory.VISITOR.defaultRetentionDays()).isEqualTo(90);
        assertThat(RetentionCategory.NOTIFICATION.defaultRetentionDays()).isEqualTo(360);
        assertThat(RetentionCategory.TEMP_UPLOAD.defaultRetentionDays()).isEqualTo(30);
    }

    @Test
    @DisplayName("each category's cutoff is computed from its policy window")
    void cutoffComputedPerCategoryFromPolicy() {
        service.runForSociety(SOCIETY_A);

        OffsetDateTime now = OffsetDateTime.ofInstant(NOW, ZoneOffset.UTC);
        assertThat(visitor.lastCutoff).isEqualTo(now.minusDays(90));
        assertThat(notification.lastCutoff).isEqualTo(now.minusDays(360));
    }

    @Test
    @DisplayName("a per-society override takes precedence over the platform default for the cutoff")
    void perSocietyOverrideWins() {
        policies.seedOverride(SOCIETY_A, RetentionCategory.VISITOR, 7, true);

        service.runForSociety(SOCIETY_A);

        OffsetDateTime now = OffsetDateTime.ofInstant(NOW, ZoneOffset.UTC);
        assertThat(visitor.lastCutoff).isEqualTo(now.minusDays(7));
    }

    @Test
    @DisplayName("a purge runs ONLY inside the society's armed scope and touches only that society")
    void purgeIsScopedToOneSocietyAndNeverTouchesAnother() {
        // Two societies each have one expired visitor record.
        visitor.add(SOCIETY_A, OffsetDateTime.ofInstant(NOW, ZoneOffset.UTC).minusDays(200));
        visitor.add(SOCIETY_B, OffsetDateTime.ofInstant(NOW, ZoneOffset.UTC).minusDays(200));

        service.runForSociety(SOCIETY_A);

        // A's expired record was purged; B's survives untouched (Req 1.10).
        assertThat(visitor.countFor(SOCIETY_A)).isZero();
        assertThat(visitor.countFor(SOCIETY_B)).isEqualTo(1);
        // Every purge happened while exactly SOCIETY_A was armed; never with no scope, never B.
        assertThat(visitor.scopesSeen).containsOnly(SOCIETY_A);
    }

    @Test
    @DisplayName("preservation: audit/security is never deleted (preserve category, zero removals)")
    void auditSecurityIsPreserved() {
        List<RetentionJobRunView> result = service.runForSociety(SOCIETY_A);

        RetentionJobRunView audit = runOf(result, RetentionCategory.AUDIT_SECURITY);
        assertThat(audit.status()).isEqualTo(RetentionJobStatus.SUCCEEDED);
        assertThat(audit.removedCount()).isZero();
    }

    @Test
    @DisplayName("temp_upload purges only expired temporary files of the armed society")
    void tempUploadPurgesExpiredTemporaryFilesOfOneSociety() {
        OffsetDateTime now = OffsetDateTime.ofInstant(NOW, ZoneOffset.UTC);
        files.add(SOCIETY_A, now.minusDays(45));
        files.add(SOCIETY_A, now.minusDays(5));
        files.add(SOCIETY_B, now.minusDays(45));

        List<RetentionJobRunView> result = service.runForSociety(SOCIETY_A);

        RetentionJobRunView temp = runOf(result, RetentionCategory.TEMP_UPLOAD);
        assertThat(temp.status()).isEqualTo(RetentionJobStatus.SUCCEEDED);
        assertThat(temp.removedCount()).isEqualTo(1);
        assertThat(files.lastCutoff).isEqualTo(now.minusDays(30));
        assertThat(files.countFor(SOCIETY_A)).isEqualTo(1);
        assertThat(files.countFor(SOCIETY_B)).isEqualTo(1);
    }

    @Test
    @DisplayName("status transitions pending -> in_progress -> succeeded, recording removed count")
    void statusReachesSucceededWithCount() {
        visitor.add(SOCIETY_A, OffsetDateTime.ofInstant(NOW, ZoneOffset.UTC).minusDays(200));
        visitor.add(SOCIETY_A, OffsetDateTime.ofInstant(NOW, ZoneOffset.UTC).minusDays(200));

        List<RetentionJobRunView> result = service.runForSociety(SOCIETY_A);

        RetentionJobRunView visitorRun = runOf(result, RetentionCategory.VISITOR);
        assertThat(visitorRun.status()).isEqualTo(RetentionJobStatus.SUCCEEDED);
        assertThat(visitorRun.removedCount()).isEqualTo(2);
        assertThat(visitorRun.startedAt()).isNotNull();
        assertThat(visitorRun.finishedAt()).isNotNull();
        // The run was persisted, not just returned.
        assertThat(runs.contains(visitorRun.id())).isTrue();
    }

    @Test
    @DisplayName("a failing SPI records ->failed with the error and never aborts the other runs")
    void failureIsCapturedAndIsolated() {
        notification.failWith("boom from notifications");
        visitor.add(SOCIETY_A, OffsetDateTime.ofInstant(NOW, ZoneOffset.UTC).minusDays(200));

        List<RetentionJobRunView> result = service.runForSociety(SOCIETY_A);

        RetentionJobRunView notificationRun = runOf(result, RetentionCategory.NOTIFICATION);
        assertThat(notificationRun.status()).isEqualTo(RetentionJobStatus.FAILED);
        assertThat(notificationRun.error()).contains("boom from notifications");
        assertThat(notificationRun.finishedAt()).isNotNull();

        // The notification failure did not stop the visitor purge from succeeding.
        RetentionJobRunView visitorRun = runOf(result, RetentionCategory.VISITOR);
        assertThat(visitorRun.status()).isEqualTo(RetentionJobStatus.SUCCEEDED);
        assertThat(visitorRun.removedCount()).isEqualTo(1);
    }

    @Test
    @DisplayName("runAll sweeps every active society, one explicit scope at a time")
    void runAllSweepsEverySociety() {
        visitor.add(SOCIETY_A, OffsetDateTime.ofInstant(NOW, ZoneOffset.UTC).minusDays(200));
        visitor.add(SOCIETY_B, OffsetDateTime.ofInstant(NOW, ZoneOffset.UTC).minusDays(200));

        List<RetentionJobRunView> result = service.runAll();

        // One run per society × category.
        assertThat(result).hasSize(2 * RetentionCategory.values().length);
        assertThat(visitor.countFor(SOCIETY_A)).isZero();
        assertThat(visitor.countFor(SOCIETY_B)).isZero();
        assertThat(visitor.scopesSeen).containsExactlyInAnyOrder(SOCIETY_A, SOCIETY_B);
    }

    @Test
    @DisplayName("a disabled policy skips the purge (zero removals, still records a succeeded run)")
    void disabledPolicySkipsPurge() {
        policies.seedOverride(SOCIETY_A, RetentionCategory.VISITOR, 90, false);
        visitor.add(SOCIETY_A, OffsetDateTime.ofInstant(NOW, ZoneOffset.UTC).minusDays(200));

        List<RetentionJobRunView> result = service.runForSociety(SOCIETY_A);

        RetentionJobRunView visitorRun = runOf(result, RetentionCategory.VISITOR);
        assertThat(visitorRun.status()).isEqualTo(RetentionJobStatus.SUCCEEDED);
        assertThat(visitorRun.removedCount()).isZero();
        assertThat(visitor.countFor(SOCIETY_A)).isEqualTo(1);
    }

    private static RetentionJobRunView runOf(List<RetentionJobRunView> runs, RetentionCategory category) {
        return runs.stream().filter(r -> r.category() == category).findFirst().orElseThrow();
    }

    // ------------------------------------------------------------------
    // Fakes
    // ------------------------------------------------------------------

    /**
     * Records the armed society around each unit of work and refuses to run a purge unless a scope
     * is armed — so the tests can prove a purge only ever ran scoped to the right society.
     */
    private final class FakeTenantJobScope implements TenantJobScope {
        UUID armed;

        @Override
        public <T> T callInSociety(UUID societyId, Supplier<T> work) {
            UUID previous = armed;
            armed = societyId;
            try {
                visitor.currentScope = societyId;
                notification.currentScope = societyId;
                files.currentScope = societyId;
                return work.get();
            } finally {
                visitor.currentScope = null;
                notification.currentScope = null;
                files.currentScope = null;
                armed = previous;
            }
        }
    }

    /** A fake visitor purge SPI: rows are kept per society and only the armed society is purged. */
    private static final class FakeVisitorRetention implements VisitorRetention {
        final Map<UUID, List<OffsetDateTime>> exitedBySociety = new HashMap<>();
        final List<UUID> scopesSeen = new ArrayList<>();
        UUID currentScope;
        OffsetDateTime lastCutoff;

        void add(UUID societyId, OffsetDateTime enteredAt) {
            rows(societyId).add(enteredAt);
        }

        private List<OffsetDateTime> rows(UUID societyId) {
            return exitedBySociety.computeIfAbsent(societyId, k -> new ArrayList<>());
        }

        int countFor(UUID societyId) {
            return rows(societyId).size();
        }

        @Override
        public int purgeExitedVisitorsEnteredBefore(UUID societyId, OffsetDateTime cutoff) {
            if (currentScope == null) {
                throw new IllegalStateException("purge ran with no society scope armed");
            }
            scopesSeen.add(currentScope);
            lastCutoff = cutoff;
            // Honour the society parameter strictly: only this society's rows are affected.
            List<OffsetDateTime> societyRows = rows(societyId);
            int before = societyRows.size();
            societyRows.removeIf(entered -> entered.isBefore(cutoff));
            return before - societyRows.size();
        }
    }

    /** A fake file purge SPI: temporary-file creation times are kept per society. */
    private static final class FakeFileStorageRetention implements FileStorageRetention {
        final Map<UUID, List<OffsetDateTime>> createdBySociety = new HashMap<>();
        UUID currentScope;
        OffsetDateTime lastCutoff;

        void add(UUID societyId, OffsetDateTime createdAt) {
            rows(societyId).add(createdAt);
        }

        private List<OffsetDateTime> rows(UUID societyId) {
            return createdBySociety.computeIfAbsent(societyId, k -> new ArrayList<>());
        }

        int countFor(UUID societyId) {
            return rows(societyId).size();
        }

        @Override
        public int purgeTemporaryFilesCreatedBefore(UUID societyId, OffsetDateTime cutoff) {
            if (currentScope == null) {
                throw new IllegalStateException("purge ran with no society scope armed");
            }
            lastCutoff = cutoff;
            List<OffsetDateTime> societyRows = rows(societyId);
            int before = societyRows.size();
            societyRows.removeIf(created -> created.isBefore(cutoff));
            return before - societyRows.size();
        }
    }

    /** A fake notification purge SPI; can be told to fail to exercise the ->failed path. */
    private static final class FakeNotificationRetention implements NotificationRetention {
        final Map<UUID, List<OffsetDateTime>> createdBysociety = new HashMap<>();
        UUID currentScope;
        OffsetDateTime lastCutoff;
        String failMessage;

        void failWith(String message) {
            this.failMessage = message;
        }

        @Override
        public int purgeNotificationsCreatedBefore(UUID societyId, OffsetDateTime cutoff) {
            if (currentScope == null) {
                throw new IllegalStateException("purge ran with no society scope armed");
            }
            lastCutoff = cutoff;
            if (failMessage != null) {
                throw new IllegalStateException(failMessage);
            }
            List<OffsetDateTime> societyRows = createdBysociety.computeIfAbsent(societyId, k -> new ArrayList<>());
            int before = societyRows.size();
            societyRows.removeIf(created -> created.isBefore(cutoff));
            return before - societyRows.size();
        }
    }

    /** Minimal {@link org.springframework.beans.factory.ObjectProvider} that always has the bean. */
    private static final class SingletonProvider<T> implements org.springframework.beans.factory.ObjectProvider<T> {
        private final T bean;

        SingletonProvider(T bean) {
            this.bean = bean;
        }

        @Override
        public T getIfAvailable() {
            return bean;
        }

        @Override
        public T getObject() {
            return bean;
        }

        @Override
        public T getObject(Object... args) {
            return bean;
        }

        @Override
        public T getIfUnique() {
            return bean;
        }
    }

    /** Stateful Mockito-backed {@link RetentionPolicyRepository} with the few methods the resolver uses. */
    private static final class PolicyStore {
        private final List<RetentionPolicy> rows = new ArrayList<>();
        private final RetentionPolicyRepository repo = mock(RetentionPolicyRepository.class);

        PolicyStore() {
            lenient().when(repo.findOverride(any(), any())).thenAnswer(i -> {
                UUID societyId = i.getArgument(0);
                String category = i.getArgument(1);
                return rows.stream()
                        .filter(p -> societyId.equals(p.getSocietyId()) && category.equals(p.getCategory()))
                        .findFirst();
            });
            lenient().when(repo.findPlatformDefault(any())).thenAnswer(i -> {
                String category = i.getArgument(0);
                return rows.stream()
                        .filter(p -> p.getSocietyId() == null && category.equals(p.getCategory()))
                        .findFirst();
            });
        }

        void seedDefault(RetentionCategory category, int days) {
            rows.add(new RetentionPolicy(null, category.dbValue(), days, true));
        }

        void seedOverride(UUID societyId, RetentionCategory category, int days, boolean enabled) {
            rows.add(new RetentionPolicy(societyId, category.dbValue(), days, enabled));
        }

        RetentionPolicyRepository repository() {
            return repo;
        }
    }

    /** Stateful Mockito-backed {@link RetentionJobRunRepository} with saveAndFlush + findById. */
    private static final class RunStore {
        private final Map<UUID, RetentionJobRun> byId = new HashMap<>();
        private final RetentionJobRunRepository repo = mock(RetentionJobRunRepository.class);

        RunStore() {
            lenient().when(repo.saveAndFlush(any(RetentionJobRun.class))).thenAnswer(i -> {
                RetentionJobRun run = i.getArgument(0);
                byId.put(run.getId(), run);
                return run;
            });
            lenient().when(repo.findById(any())).thenAnswer(i -> Optional.ofNullable(byId.get(i.getArgument(0))));
        }

        boolean contains(UUID id) {
            return byId.containsKey(id);
        }

        RetentionJobRunRepository repository() {
            return repo;
        }
    }
}
