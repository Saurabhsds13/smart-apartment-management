package com.societix.tenancy.api;

/**
 * Platform-wide <strong>aggregate</strong> society counts (task 32.2; Req 13.6, 13.7, 1.14).
 *
 * <p>This value object carries only totals computed by {@code count} queries over the platform-level
 * {@code societies} table. It deliberately holds <em>no</em> per-society identity or any
 * tenant-owned row: a platform metrics view is aggregate-only, so a Platform_Admin can gauge the
 * size and health of the platform without any individual society's data leaking into the response
 * (Req 13.6). Any look into a specific society's data must instead go through the separate, audited
 * drill-down path (Req 13.7).
 *
 * <p>Invariant: {@code total == active + suspended}, since every society is in exactly one of the
 * two lifecycle states (mirrored by the {@code ck_societies_status} CHECK constraint).
 *
 * @param totalSocieties     the total number of societies on the platform
 * @param activeSocieties    how many are active (operational, sign-in allowed)
 * @param suspendedSocieties how many are suspended (sign-in blocked, data retained, BR9)
 */
public record PlatformMetrics(
        long totalSocieties,
        long activeSocieties,
        long suspendedSocieties) {
}
