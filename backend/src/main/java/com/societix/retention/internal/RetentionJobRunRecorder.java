package com.societix.retention.internal;

import java.time.OffsetDateTime;
import java.util.UUID;

import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import com.societix.retention.api.RetentionCategory;

/**
 * Persists {@link RetentionJobRun} status transitions each in <strong>its own</strong> transaction
 * ({@link Propagation#REQUIRES_NEW}), so a run's recorded status survives even when the separate,
 * tenant-scoped purge transaction rolls back on failure, and so one run's record is never entangled
 * with another's (task 35.1; Req 20.3, 20.5, 1.10).
 */
@Component
class RetentionJobRunRecorder {

    private final RetentionJobRunRepository runs;

    RetentionJobRunRecorder(RetentionJobRunRepository runs) {
        this.runs = runs;
    }

    /** Create a PENDING run and immediately move it to IN_PROGRESS; returns the persisted id. */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public UUID begin(UUID societyId, RetentionCategory category, OffsetDateTime at) {
        RetentionJobRun run = new RetentionJobRun(societyId, category);
        run.markInProgress(at);
        return runs.saveAndFlush(run).getId();
    }

    /** Record a successful run with the number of rows removed. */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public RetentionJobRun succeed(UUID runId, int removed, OffsetDateTime at) {
        RetentionJobRun run = runs.findById(runId).orElseThrow();
        run.markSucceeded(removed, at);
        return runs.saveAndFlush(run);
    }

    /** Record a failed run with the captured error; never rethrows into the sweep. */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public RetentionJobRun fail(UUID runId, String error, OffsetDateTime at) {
        RetentionJobRun run = runs.findById(runId).orElseThrow();
        run.markFailed(error, at);
        return runs.saveAndFlush(run);
    }
}
