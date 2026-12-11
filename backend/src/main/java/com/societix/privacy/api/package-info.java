/**
 * Public API of the <strong>privacy</strong> module.
 *
 * <p>Responsibility: privacy notice and processing purposes, consent and lawful-ground records, and
 * data-principal (access, correction, erasure) requests. LEGAL-REVIEW-PENDING: capability only; DPDP
 * interpretation needs qualified Indian counsel sign-off before commercial launch (RD10, OQ10).
 *
 * <p>Allowed dependencies: tenancy, authorization, audit, identity (api only). Other modules must not
 * reach into {@code com.societix.privacy.internal}; ArchUnit tests enforce this boundary.
 */
package com.societix.privacy.api;