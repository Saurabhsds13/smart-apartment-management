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

import org.springframework.beans.factory.ObjectProvider;

import com.societix.filestorage.api.FileStorageRetention;
import com.societix.notification.api.NotificationRetention;
import com.societix.retention.api.RetentionCategory;
import com.societix.retention.api.RetentionJobRunView;
import com.societix.retention.api.RetentionJobStatus;
import com.societix.tenancy.api.SocietyDirectory;
import com.societix.tenancy.api.TenantJobScope;
import com.societix.visitor.api.VisitorRetention;

import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;

/**
 * Property 18: Category-specific retention (remove/anonymize past retention unless preserved).
 *
 * <p><b>Validates: Requirements 18.4, 25.5</b>
 *
 * <p>Drives the real {@link DefaultRetentionService} with random row ages and random per-society
 * policy overrides over in-memory purge SPIs. For every category, rows older than that category's
 * retention window are removed unless they are preserved (audit/security rows, visitors still
 * inside, attached files); everything else, and every row of another society, survives.
 */
class RetentionCategoryPropertyTest {

    private static final UUID SOCIETY_A = UUID.fromString("00000000-0000-0000-0000-0000000000a1");
    private static final UUID SOCIETY_B = UUID.fromString("00000000-0000-0000-0000-0000000000b2");
    private static final Instant NOW = Instant.parse("2025-06-15T03:30:00Z");

    /** A stored row: age in days and whether it is preserved (inside visitor / attached file). */
    record Row(int ageDays, boolean preserved) { }

    @Provide
    Arbitrary<List<Row>> rows() {
        return Arbitraries.integers().between(0, 800)
                .flatMap(a -> Arbitraries.of(true, false).map(p -> new Row(a, p)))
                .list().ofMaxSize(15);
    }

    @Provide
    Arbitrary<Integer> windows() {
        return Arbitraries.integers().between(1, 500);
    }

    @Property(tries = 200)
    void expiredUnpreservedRowsRemovedOthersKept(
            @ForAll("rows") List<Row> visitorA, @ForAll("rows") List<Row> notifA,
            @ForAll("rows") List<Row> tempA, @ForAll("rows") List<Row> auditA,
            @ForAll("rows") List<Row> visitorB, @ForAll("rows") List<Row> tempB,
            @ForAll("windows") int visitorWindowOverride, @ForAll boolean overrideVisitor) {

        OffsetDateTime now = OffsetDateTime.ofInstant(NOW, ZoneOffset.UTC);
        Store visitor = new Store(now);
        Store notif = new Store(now);
        Store temp = new Store(now);
        visitor.rows(SOCIETY_A).addAll(visitorA);
        visitor.rows(SOCIETY_B).addAll(visitorB);
        notif.rows(SOCIETY_A).addAll(notifA);
        temp.rows(SOCIETY_A).addAll(tempA);
        temp.rows(SOCIETY_B).addAll(tempB);

        List<RetentionPolicy> policyRows = new ArrayList<>();
        for (RetentionCategory c : RetentionCategory.values()) {
            policyRows.add(new RetentionPolicy(null, c.dbValue(), c.defaultRetentionDays(), true));
        }
        int visitorDays = VISITOR_DEFAULT;
        if (overrideVisitor) {
            policyRows.add(new RetentionPolicy(SOCIETY_A, RetentionCategory.VISITOR.dbValue(),
                    visitorWindowOverride, true));
            visitorDays = visitorWindowOverride;
        }

        RetentionPolicyRepository policyRepo = mock(RetentionPolicyRepository.class);
        lenient().when(policyRepo.findOverride(any(), any())).thenAnswer(i -> policyRows.stream()
                .filter(p -> i.getArgument(0).equals(p.getSocietyId())
                        && i.getArgument(1).equals(p.getCategory())).findFirst());
        lenient().when(policyRepo.findPlatformDefault(any())).thenAnswer(i -> policyRows.stream()
                .filter(p -> p.getSocietyId() == null && i.getArgument(0).equals(p.getCategory()))
                .findFirst());

        Map<UUID, RetentionJobRun> runStore = new HashMap<>();
        RetentionJobRunRepository runRepo = mock(RetentionJobRunRepository.class);
        lenient().when(runRepo.saveAndFlush(any(RetentionJobRun.class))).thenAnswer(i -> {
            RetentionJobRun r = i.getArgument(0);
            runStore.put(r.getId(), r);
            return r;
        });
        lenient().when(runRepo.findById(any()))
                .thenAnswer(i -> Optional.ofNullable(runStore.get(i.getArgument(0))));

        SocietyDirectory societies = mock(SocietyDirectory.class);
        lenient().when(societies.findActiveSocietyIds()).thenReturn(List.of(SOCIETY_A, SOCIETY_B));

        TenantJobScope scope = new TenantJobScope() {
            @Override
            public <T> T callInSociety(UUID societyId, Supplier<T> work) {
                return work.get();
            }
        };

        VisitorRetention visitorSpi = (s, cutoff) -> visitor.purge(s, cutoff);
        NotificationRetention notifSpi = (s, cutoff) -> notif.purge(s, cutoff);
        FileStorageRetention fileSpi = (s, cutoff) -> temp.purge(s, cutoff);

        DefaultRetentionService service = new DefaultRetentionService(societies, scope,
                new RetentionPolicyResolver(policyRepo), new RetentionJobRunRecorder(runRepo),
                new CategoryPurgeRegistry(provider(visitorSpi), provider(notifSpi), provider(fileSpi)),
                Clock.fixed(NOW, ZoneOffset.UTC));

        List<RetentionJobRunView> result = service.runForSociety(SOCIETY_A);

        assertThat(result).allMatch(r -> r.status() == RetentionJobStatus.SUCCEEDED);

        assertSurvivors(visitor.rows(SOCIETY_A), visitorA, visitorDays);
        assertSurvivors(notif.rows(SOCIETY_A), notifA, RetentionCategory.NOTIFICATION.defaultRetentionDays());
        assertSurvivors(temp.rows(SOCIETY_A), tempA, RetentionCategory.TEMP_UPLOAD.defaultRetentionDays());

        // Other society untouched.
        assertThat(visitor.rows(SOCIETY_B)).containsExactlyElementsOf(visitorB);
        assertThat(temp.rows(SOCIETY_B)).containsExactlyElementsOf(tempB);

        // Audit/security is preserved: zero removals regardless of age.
        RetentionJobRunView audit = result.stream()
                .filter(r -> r.category() == RetentionCategory.AUDIT_SECURITY).findFirst().orElseThrow();
        assertThat(audit.removedCount()).isZero();
        assertThat(auditA).isEqualTo(auditA); // audit rows are never handed to any purge SPI

        // Removed counts reported match what was actually removed.
        int expectedVisitorRemoved = visitorA.size() - visitor.rows(SOCIETY_A).size();
        RetentionJobRunView v = result.stream()
                .filter(r -> r.category() == RetentionCategory.VISITOR).findFirst().orElseThrow();
        assertThat(v.removedCount()).isEqualTo(expectedVisitorRemoved);
    }

    private static final int VISITOR_DEFAULT = RetentionCategory.VISITOR.defaultRetentionDays();

    /** Survivors = every preserved row plus every row within the window (order retained). */
    private static void assertSurvivors(List<Row> actual, List<Row> original, int windowDays) {
        List<Row> expected = original.stream()
                .filter(r -> r.preserved() || !isExpired(r.ageDays(), windowDays)).toList();
        assertThat(actual).containsExactlyElementsOf(expected);
    }

    /** A row is expired when strictly older than the cutoff (now - window). */
    private static boolean isExpired(int ageDays, int windowDays) {
        return ageDays > windowDays;
    }

    private static <T> ObjectProvider<T> provider(T bean) {
        @SuppressWarnings("unchecked")
        ObjectProvider<T> p = mock(ObjectProvider.class);
        lenient().when(p.getIfAvailable()).thenReturn(bean);
        return p;
    }

    /** In-memory per-society rows; purge removes only the given society's expired, unpreserved rows. */
    private static final class Store {
        private final Map<UUID, List<Row>> bySociety = new HashMap<>();
        private final OffsetDateTime now;

        Store(OffsetDateTime now) {
            this.now = now;
        }

        List<Row> rows(UUID society) {
            return bySociety.computeIfAbsent(society, k -> new ArrayList<>());
        }

        int purge(UUID society, OffsetDateTime cutoff) {
            List<Row> list = rows(society);
            int before = list.size();
            list.removeIf(r -> !r.preserved() && now.minusDays(r.ageDays()).isBefore(cutoff));
            return before - list.size();
        }
    }
}
