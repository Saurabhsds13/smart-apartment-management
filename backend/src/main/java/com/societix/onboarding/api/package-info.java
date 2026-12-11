/**
 * Public API of the <strong>onboarding</strong> module (task 39.2; Req 4.1, 13.1).
 *
 * <p>Responsibility: the guided onboarding checklist for a freshly created Society and the bulk
 * import of flats and resident associations from CSV, with a validate-first preview and an atomic,
 * audited commit. The module owns no property or resident tables: all changes go through
 * {@code societyproperty.api} and {@code resident.api}. Only this {@code api} package is public;
 * ArchUnit tests enforce the boundary.
 */
package com.societix.onboarding.api;