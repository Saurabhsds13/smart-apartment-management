/**
 * Public API of the <strong>billing</strong> module.
 *
 * <p>Responsibility: versioned charge rules and invoice generation.
 *
 * <p>Holds the in-process service interfaces and DTOs other modules may depend on.
 * Allowed dependencies: societyproperty, audit, and resident (read-only flat associations, to
 * scope residents' invoice reads to their own flats). Other modules must not reach into
 * {@code com.societix.billing.internal}; ArchUnit tests enforce this boundary.
 *
 * <p>{@link com.societix.billing.api.PaidAmountProvider} is a service-provider interface: billing
 * declares it and the downstream payments module implements it, so the collection-status read
 * model can show paid amounts without billing depending on payments.
 */
package com.societix.billing.api;
