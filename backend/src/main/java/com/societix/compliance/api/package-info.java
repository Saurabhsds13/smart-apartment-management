/**
 * Public API of the <strong>compliance</strong> module (task 36.2; Req 25.4, 25.6-25.9).
 *
 * <p>Responsibility: DPDP-readiness <em>capabilities</em>: grievance workflow, personal-data breach
 * records, processor/vendor records, children's-data handling flags, and tenant-termination export
 * and deletion. LEGAL-REVIEW-PENDING: these are capabilities, not a compliance claim (RD10, OQ10).
 *
 * <p>Other modules contribute to tenant-termination export/deletion by implementing
 * {@link com.societix.compliance.api.SocietyDataContributor}. Only this {@code api} package is
 * public; ArchUnit tests enforce the boundary.
 */
package com.societix.compliance.api;