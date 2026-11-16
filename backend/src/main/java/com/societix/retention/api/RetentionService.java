package com.societix.retention.api;

import java.util.List;
import java.util.UUID;

/**
 * Category-specific data-retention orchestration (task 35.1; Req 1.10, 18.4, 20.3, 20.5, 25.5,
 * BR14; design "Data Retention and Privacy Controls" + "Background Processing and Scheduled Jobs").
 *
 * <p>For each Society and each {@link RetentionCategory}, a retention run resolves the effective
 * retention window (per-society override → platform default → the category's approved default),
 * computes the cutoff from the current time, arms an explicit single-society tenant scope
 * (Hibernate filter + RLS GUC), and removes or anonymizes expired data via the owning module's
 * tenant-scoped purge SPI — subject to financial, audit, and legal-hold preservation. Each run is
 * recorded in {@code retention_job_runs} with its status transitioning
 * {@code pending → in_progress → succeeded | failed}; a failure in one Society/category never aborts
 * or leaks into another (Req 1.10).
 *
 * <p>The scheduled trigger lives behind a runner; this service exposes the directly-callable core so
 * operators (and tests) can run retention on demand without waiting for the schedule.
 */
public interface RetentionService {

    /**
     * Runs retention for every active Society and every category, one Society at a time under its
     * own explicit tenant scope. Returns the recorded run of each execution. A failure in one
     * run is captured on that run's record and does not stop the others.
     *
     * @return the recorded runs produced by this sweep (one per society × category)
     */
    List<RetentionJobRunView> runAll();

    /**
     * Runs retention for a single Society across all categories, under that Society's explicit
     * tenant scope. Returns the recorded runs (one per category).
     *
     * @param societyId the Society to purge (never {@code null})
     * @return the recorded runs for this Society
     */
    List<RetentionJobRunView> runForSociety(UUID societyId);
}
