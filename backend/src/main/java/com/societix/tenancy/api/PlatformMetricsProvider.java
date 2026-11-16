package com.societix.tenancy.api;

/**
 * Supplies platform-wide <strong>aggregate</strong> society metrics to the platform-admin module
 * (task 32.2; Req 13.6, 13.7, 1.14).
 *
 * <p>{@code societies} is the platform-level tenant root (not tenant-owned), so this lookup is not
 * tenant-scoped. It exposes a single read that returns only {@link PlatformMetrics aggregate
 * counts} — the totals needed for a platform dashboard — and never a specific society's row. That
 * is the data-side half of Req 13.6/13.7: the metrics path presents aggregates; any access to an
 * individual society's tenant-owned data is reserved for the distinct, audited drill-down path.
 *
 * <p>Authorization for the overall metrics operation ({@code PLATFORM_METRICS_VIEW}, platform
 * scope) is enforced by the caller (the {@code platform-admin} module); this provider is a pure
 * aggregate read.
 */
public interface PlatformMetricsProvider {

    /**
     * Returns the current platform-wide aggregate society counts (Req 13.7).
     *
     * @return the aggregate metrics (never {@code null}); carries only totals, no per-society data
     */
    PlatformMetrics societyMetrics();
}
