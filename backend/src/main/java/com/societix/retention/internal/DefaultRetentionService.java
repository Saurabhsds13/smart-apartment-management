package com.societix.retention.internal;

import java.time.Clock;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import com.societix.retention.api.RetentionCategory;
import com.societix.retention.api.RetentionJobRunView;
import com.societix.retention.api.RetentionService;
import com.societix.tenancy.api.SocietyDirectory;
import com.societix.tenancy.api.TenantJobScope;

/**
 * Default {@link RetentionService} (task 35.1; Req 1.10, 18.4, 20.3, 20.5, 25.5, BR14).
 *
 * <h2>How a sweep works</h2>
 * {@link #runAll()} asks the platform {@link SocietyDirectory} for every active Society and runs
 * {@link #runForSociety(UUID)} for each — one Society at a time. For each category of that Society:
 * <ol>
 *   <li>the effective retention window is resolved (per-society override → platform default →
 *       approved default) and the cutoff is computed from the clock;</li>
 *   <li>a {@code retention_job_runs} row is created and moved to {@code in_progress} in its own
 *       transaction (so the status is durable regardless of the purge's outcome);</li>
 *   <li>the category's purge runs inside an explicit single-society tenant scope armed by
 *       {@link TenantJobScope#callInSociety} — the Hibernate filter and the RLS GUC are both set to
 *       exactly this Society before any row is touched, so no other Society's rows are reachable
 *       (Req 1.10);</li>
 *   <li>the run is recorded {@code succeeded} with the removed count, or {@code failed} with the
 *       captured error — and a failure in one (society, category) never aborts the others.</li>
 * </ol>
 *
 * <h2>Preservation (Req 18.4, 25.5, design "Data Retention")</h2>
 * <ul>
 *   <li><b>audit_security</b> — {@code audit_records} are immutable, append-only, and
 *       financial-adjacent (V3), and the runtime role is even denied UPDATE/DELETE on them. This
 *       category is therefore treated as <b>preserve</b>: its purge is a deliberate, documented
 *       no-op (zero removals), honoring the design's "subject to audit preservation" rule rather
 *       than hard-deleting audit history.</li>
 *   <li><b>visitor</b> — only EXITED visitor records older than the cutoff are removed; a visitor
 *       still inside is preserved (handled in the visitor purge SPI).</li>
 *   <li><b>notification</b> — notifications older than the cutoff (and their delivery rows) are
 *       removed; they carry no financial/audit/legal-hold integrity.</li>
 *   <li><b>temp_upload</b> — the {@code files} table lands with task 34.2; until a files purge SPI
 *       exists this category's purge is a documented no-op (zero removals).</li>
 * </ul>
 * Financial data (invoices, receipts, allocations, ledger) is never a retention category here and
 * is never touched.
 */
@Service
class DefaultRetentionService implements RetentionService {

    private static final Logger log = LoggerFactory.getLogger(DefaultRetentionService.class);

    private final SocietyDirectory societies;
    private final TenantJobScope tenantJobScope;
    private final RetentionPolicyResolver policyResolver;
    private final RetentionJobRunRecorder recorder;
    private final CategoryPurgeRegistry purgers;
    private final Clock clock;

    DefaultRetentionService(SocietyDirectory societies,
                            TenantJobScope tenantJobScope,
                            RetentionPolicyResolver policyResolver,
                            RetentionJobRunRecorder recorder,
                            CategoryPurgeRegistry purgers,
                            Clock clock) {
        this.societies = societies;
        this.tenantJobScope = tenantJobScope;
        this.policyResolver = policyResolver;
        this.recorder = recorder;
        this.purgers = purgers;
        this.clock = clock;
    }

    @Override
    public List<RetentionJobRunView> runAll() {
        List<RetentionJobRunView> all = new ArrayList<>();
        for (UUID societyId : societies.findActiveSocietyIds()) {
            all.addAll(runForSociety(societyId));
        }
        return all;
    }

    @Override
    public List<RetentionJobRunView> runForSociety(UUID societyId) {
        Objects.requireNonNull(societyId, "societyId must not be null");
        List<RetentionJobRunView> results = new ArrayList<>();
        for (RetentionCategory category : RetentionCategory.values()) {
            results.add(runOne(societyId, category));
        }
        return results;
    }

    /**
     * Runs one (society, category) in isolation: records status transitions in their own
     * transactions and runs the purge under the society's explicit tenant scope. Never throws — a
     * failure is captured on this run's record so the sweep continues (Req 1.10).
     */
    private RetentionJobRunView runOne(UUID societyId, RetentionCategory category) {
        OffsetDateTime now = OffsetDateTime.now(clock);
        UUID runId = recorder.begin(societyId, category, now);
        try {
            Optional<Integer> retentionDays = policyResolver.resolveRetentionDays(societyId, category);
            int removed = 0;
            if (retentionDays.isPresent()) {
                OffsetDateTime cutoff = now.minusDays(retentionDays.get());
                // CRITICAL (Req 1.10): the purge runs ONLY inside this society's armed scope. The
                // Hibernate filter and RLS GUC are set to exactly societyId before any row is read
                // or deleted, so another society's rows can never be touched.
                final OffsetDateTime finalCutoff = cutoff;
                removed = tenantJobScope.callInSociety(societyId,
                        () -> purgers.purge(category, societyId, finalCutoff));
            }
            return toView(recorder.succeed(runId, removed, OffsetDateTime.now(clock)));
        } catch (RuntimeException ex) {
            log.warn("Retention run failed for society {} category {}: {}",
                    societyId, category.dbValue(), ex.toString());
            return toView(recorder.fail(runId, ex.toString(), OffsetDateTime.now(clock)));
        }
    }

    private static RetentionJobRunView toView(RetentionJobRun run) {
        return new RetentionJobRunView(
                run.getId(),
                run.getSocietyId(),
                run.getCategory(),
                run.getStatus(),
                run.getStartedAt(),
                run.getFinishedAt(),
                run.getRemovedCount(),
                run.getError());
    }
}
