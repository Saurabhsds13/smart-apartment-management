package com.societix.retention.internal;

import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.UUID;

import com.societix.common.api.Uuids;
import com.societix.retention.api.RetentionCategory;
import com.societix.retention.api.RetentionJobStatus;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/**
 * One recorded execution of a retention job for a single {@code (society, category)} pair (task
 * 35.1; Req 20.3, 20.5). Carries the bulk/async status as it transitions
 * {@code pending → in_progress → succeeded | failed}, the start/finish times, the number of rows
 * removed, and, on failure, the captured error.
 *
 * <p>A plain operational entity (not {@code TenantOwnedEntity}): it is job metadata written by the
 * privileged retention subsystem, carries its {@code society_id} explicitly per run, and is not
 * routed through the per-request tenant-scoping layer.
 */
@Entity
@Table(name = "retention_job_runs")
public class RetentionJobRun {

    /** Max length stored for a captured error (DB column is TEXT; we trim defensively). */
    static final int ERROR_MAX = 4000;

    @Id
    @Column(name = "id", nullable = false, updatable = false)
    private UUID id;

    @Column(name = "society_id", nullable = false, updatable = false)
    private UUID societyId;

    @Column(name = "category", nullable = false, updatable = false)
    private String category;

    @Column(name = "status", nullable = false)
    private String status;

    @Column(name = "started_at")
    private OffsetDateTime startedAt;

    @Column(name = "finished_at")
    private OffsetDateTime finishedAt;

    @Column(name = "removed_count", nullable = false)
    private int removedCount;

    @Column(name = "error")
    private String error;

    @Column(name = "created_at", nullable = false, updatable = false, insertable = false)
    private OffsetDateTime createdAt;

    @Column(name = "updated_at", nullable = false, updatable = false, insertable = false)
    private OffsetDateTime updatedAt;

    protected RetentionJobRun() {
        // for JPA
    }

    /** A fresh run in {@link RetentionJobStatus#PENDING}. */
    RetentionJobRun(UUID societyId, RetentionCategory category) {
        this.id = Uuids.v7();
        this.societyId = societyId;
        this.category = category.dbValue();
        this.status = RetentionJobStatus.PENDING.dbValue();
        this.removedCount = 0;
    }

    /** Transition PENDING → IN_PROGRESS, stamping the start time. */
    void markInProgress(OffsetDateTime at) {
        this.status = RetentionJobStatus.IN_PROGRESS.dbValue();
        this.startedAt = at;
    }

    /** Transition IN_PROGRESS → SUCCEEDED, recording how many rows were removed. */
    void markSucceeded(int removed, OffsetDateTime at) {
        this.status = RetentionJobStatus.SUCCEEDED.dbValue();
        this.removedCount = Math.max(0, removed);
        this.finishedAt = at;
        this.error = null;
    }

    /** Transition IN_PROGRESS → FAILED, capturing the error (never aborting the overall sweep). */
    void markFailed(String message, OffsetDateTime at) {
        this.status = RetentionJobStatus.FAILED.dbValue();
        this.finishedAt = at;
        String safe = message == null ? "unknown error" : message;
        this.error = safe.length() > ERROR_MAX ? safe.substring(0, ERROR_MAX) : safe;
    }

    static OffsetDateTime nowUtc(OffsetDateTime candidate) {
        return candidate != null ? candidate : OffsetDateTime.now(ZoneOffset.UTC);
    }

    public UUID getId() {
        return id;
    }

    public UUID getSocietyId() {
        return societyId;
    }

    public RetentionCategory getCategory() {
        return RetentionCategory.fromDbValue(category);
    }

    public RetentionJobStatus getStatus() {
        switch (status) {
            case "pending":
                return RetentionJobStatus.PENDING;
            case "in_progress":
                return RetentionJobStatus.IN_PROGRESS;
            case "succeeded":
                return RetentionJobStatus.SUCCEEDED;
            case "failed":
                return RetentionJobStatus.FAILED;
            default:
                throw new IllegalStateException("Unknown status: " + status);
        }
    }

    public OffsetDateTime getStartedAt() {
        return startedAt;
    }

    public OffsetDateTime getFinishedAt() {
        return finishedAt;
    }

    public int getRemovedCount() {
        return removedCount;
    }

    public String getError() {
        return error;
    }
}
