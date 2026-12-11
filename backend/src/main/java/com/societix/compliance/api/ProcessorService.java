package com.societix.compliance.api;

import java.util.List;
import java.util.UUID;

/**
 * Processor and vendor records for personal-data processing (task 36.2; Req 25.7, 25.10). Requires
 * {@code PRIVACY_REQUEST_HANDLE}; the scoping rules match {@link BreachService}.
 * LEGAL-REVIEW-PENDING (RD10, OQ10).
 */
public interface ProcessorService {

    ProcessorRecordView record(UUID societyId, String vendor, String purpose);

    List<ProcessorRecordView> list();
}