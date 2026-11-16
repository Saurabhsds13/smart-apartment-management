package com.societix.tenancy.internal;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.societix.tenancy.api.PlatformMetrics;
import com.societix.tenancy.api.PlatformMetricsProvider;

/**
 * {@link PlatformMetricsProvider} backed by {@code count} queries over the platform-level
 * {@code societies} table (task 32.2; Req 13.6, 13.7, 1.14).
 *
 * <p>Every figure is produced by a {@link SocietyRepository#countByStatus(SocietyStatus) count}
 * query — the method never loads a society row — so the result is a pure aggregate with no
 * cross-tenant row-level data. This is the aggregate-only guarantee behind Req 13.6: a platform
 * metrics read reveals totals, not any individual society's data.
 */
@Service
class DefaultPlatformMetricsProvider implements PlatformMetricsProvider {

    private final SocietyRepository societyRepository;

    DefaultPlatformMetricsProvider(SocietyRepository societyRepository) {
        this.societyRepository = societyRepository;
    }

    @Override
    @Transactional(readOnly = true)
    public PlatformMetrics societyMetrics() {
        long active = societyRepository.countByStatus(SocietyStatus.active);
        long suspended = societyRepository.countByStatus(SocietyStatus.suspended);
        return new PlatformMetrics(active + suspended, active, suspended);
    }
}
