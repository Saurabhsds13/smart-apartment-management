package com.societix.retention.api;

/**
 * Bulk/async status of one retention job execution (task 35.1; Req 20.3, 20.5). Every
 * {@code (society, category)} run transitions {@link #PENDING} → {@link #IN_PROGRESS} →
 * {@link #SUCCEEDED} or {@link #FAILED}.
 */
public enum RetentionJobStatus {

    PENDING("pending"),
    IN_PROGRESS("in_progress"),
    SUCCEEDED("succeeded"),
    FAILED("failed");

    private final String dbValue;

    RetentionJobStatus(String dbValue) {
        this.dbValue = dbValue;
    }

    /** The {@code status} value stored in {@code retention_job_runs}. */
    public String dbValue() {
        return dbValue;
    }
}
