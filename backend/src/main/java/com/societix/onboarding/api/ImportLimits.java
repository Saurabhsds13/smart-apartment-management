package com.societix.onboarding.api;

import java.util.Set;

/** Upload limits for CSV imports (task 39.2). The transport ceiling in application.yml is higher. */
public final class ImportLimits {

    /** Largest accepted file, in bytes (1 MiB). */
    public static final long MAX_BYTES = 1024L * 1024;

    /** Most data rows (excluding the header) in one file. */
    public static final int MAX_ROWS = 2000;

    /** Most row errors reported back; the report says when it was truncated. */
    public static final int MAX_REPORTED_ERRORS = 100;

    /** Content types accepted for a CSV upload (some browsers label CSV as Excel or plain text). */
    public static final Set<String> ALLOWED_CONTENT_TYPES =
            Set.of("text/csv", "text/plain", "application/csv", "application/vnd.ms-excel");

    private ImportLimits() {
    }
}