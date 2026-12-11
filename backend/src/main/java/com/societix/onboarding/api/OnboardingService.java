package com.societix.onboarding.api;

import java.util.List;

import com.societix.common.api.ValidationException;

/**
 * Guided onboarding and CSV data import for the CURRENT Society (task 39.2; Req 4.1, 13.1). The
 * Society is the server-derived Tenant_Context; no method accepts a society id.
 *
 * <p>Authorization is server-side: FLATS imports require {@code PROPERTY_STRUCTURE_MANAGE} and
 * RESIDENTS imports require {@code RESIDENT_MANAGE}. The checklist and history require
 * {@code PROPERTY_STRUCTURE_MANAGE}; the checklist's resident step appears only to actors holding
 * {@code RESIDENT_MANAGE}.
 *
 * <p>Imports are all-or-nothing. {@link #preview} reports every problem without writing, and
 * {@link #commit} re-validates and then writes everything in one transaction, with one audit entry
 * per created record plus one for the batch. Files are parsed in memory and never stored.
 */
public interface OnboardingService {

    /** Checklist of what is already set up (buildings, flats, residents). */
    OnboardingProgress progress();

    /**
     * Validates a CSV file and reports what a commit would do.
     *
     * @throws ValidationException if the file itself is unacceptable (empty, too large, too many
     *     rows, wrong type or encoding, missing or unknown columns)
     */
    ImportReport preview(ImportKind kind, String filename, String contentType, byte[] content);

    /**
     * Commits a CSV file after re-validating it.
     *
     * @throws ValidationException if the file or any row is invalid; nothing is written
     */
    ImportResult commit(ImportKind kind, String filename, String contentType, byte[] content);

    /** Committed imports, newest first. */
    List<ImportBatchView> history();
}