/**
 * Public API of the <strong>retention</strong> module (task 35.1; Req 1.10, 18.4, 20.3, 20.5, 25.5,
 * BR14).
 *
 * <p>Responsibility: category-specific, configurable data-retention policies and the scheduled,
 * tenant-scoped background jobs that remove or anonymize expired data subject to financial, audit,
 * and legal-hold preservation. The module owns {@code retention_policies} and
 * {@code retention_job_runs}; it never reaches into another module's tables — it purges each
 * category through that owning module's tenant-scoped purge SPI
 * ({@link com.societix.visitor.api.VisitorRetention},
 * {@link com.societix.notification.api.NotificationRetention}).
 *
 * <p>Holds the in-process service interface and DTOs other modules may depend on.
 * Allowed dependencies: tenancy (TenantJobScope + society registry), visitor, notification, audit.
 * Other modules must not reach into {@code com.societix.retention.internal}; ArchUnit tests enforce
 * this boundary.
 */
package com.societix.retention.api;
