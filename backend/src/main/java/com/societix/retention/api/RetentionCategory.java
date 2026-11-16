package com.societix.retention.api;

/**
 * The data categories subject to configurable, category-specific retention (task 35.1; Req 18.4,
 * 25.5, BR14, RD4 provisional defaults).
 *
 * <p>Each category carries its RD4 provisional approved default window (in days) and the human
 * description of that window. The default is the fallback the retention service uses when no policy
 * row is configured; a policy row (platform default or per-society override) overrides it.
 *
 * <ul>
 *   <li>{@link #AUDIT_SECURITY} — audit/security records, 12 months. Audit records are immutable,
 *       append-only, and financial-adjacent (V3); the retention job treats this category as
 *       <strong>preserve / non-destructive</strong> and performs no deletion (see
 *       {@code DefaultRetentionService}).</li>
 *   <li>{@link #VISITOR} — visitor records, 90 days. Exited records older than the window are
 *       removed; visitors still inside are preserved.</li>
 *   <li>{@link #NOTIFICATION} — in-app notifications and their external-delivery rows, 12 months.</li>
 *   <li>{@link #TEMP_UPLOAD} — temporary file uploads, 30 days. The {@code files} table lands with
 *       task 34.2; until then this category's purge is a documented no-op.</li>
 * </ul>
 */
public enum RetentionCategory {

    AUDIT_SECURITY("audit_security", 360, "12 months"),
    VISITOR("visitor", 90, "90 days"),
    NOTIFICATION("notification", 360, "12 months"),
    TEMP_UPLOAD("temp_upload", 30, "30 days");

    private final String dbValue;
    private final int defaultRetentionDays;
    private final String defaultDescription;

    RetentionCategory(String dbValue, int defaultRetentionDays, String defaultDescription) {
        this.dbValue = dbValue;
        this.defaultRetentionDays = defaultRetentionDays;
        this.defaultDescription = defaultDescription;
    }

    /** The {@code category} value stored in {@code retention_policies}/{@code retention_job_runs}. */
    public String dbValue() {
        return dbValue;
    }

    /** The RD4 provisional approved default retention window, in days. */
    public int defaultRetentionDays() {
        return defaultRetentionDays;
    }

    /** Human description of the approved default window (e.g. {@code "12 months"}). */
    public String defaultDescription() {
        return defaultDescription;
    }

    /** Resolves a category from its stored {@code dbValue}. */
    public static RetentionCategory fromDbValue(String value) {
        for (RetentionCategory c : values()) {
            if (c.dbValue.equals(value)) {
                return c;
            }
        }
        throw new IllegalArgumentException("Unknown retention category: " + value);
    }
}
