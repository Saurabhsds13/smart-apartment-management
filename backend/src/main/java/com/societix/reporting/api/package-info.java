/**
 * Public API of the <strong>reporting</strong> module.
 *
 * <p>Responsibility: tenant-scoped, read-only financial/collection and operational reports
 * (design.md "Module Responsibilities"; Req 14.1-14.6).
 *
 * <p>Holds the report service interface and its DTOs. The module composes read-model sources from
 * other modules (billing, maintenance, visitor, facility-booking) under the requester's
 * Tenant_Context and never writes any data, so generating a report changes no state. Other modules
 * must not reach into {@code com.societix.reporting.internal}; ArchUnit tests enforce this
 * boundary. Reporting is a leaf module — nothing depends on it — so its dependencies introduce no
 * cycle.
 */
package com.societix.reporting.api;
