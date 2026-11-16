package com.societix.platformadmin.internal;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.societix.platformadmin.api.PlatformAdministrationService;
import com.societix.platformadmin.api.PlatformAdministrationService.PlatformMetricsView;

/**
 * Platform-administration endpoint for aggregate platform metrics (task 32.2; Req 13.6, 13.7,
 * 1.14).
 *
 * <p>{@code GET /api/v1/platform/metrics} returns only aggregate society counts — never any single
 * society's tenant-owned data — so a Platform_Admin gauges platform size/health without a
 * cross-tenant leak. Authorization ({@code PLATFORM_METRICS_VIEW}, platform scope) is enforced
 * server-side in {@link PlatformAdministrationService#platformMetrics()}; a non-platform-admin is
 * answered {@code 403} by the global exception handler.
 */
@RestController
@RequestMapping("/api/v1/platform/metrics")
class PlatformMetricsController {

    private final PlatformAdministrationService administrationService;

    PlatformMetricsController(PlatformAdministrationService administrationService) {
        this.administrationService = administrationService;
    }

    /** Aggregate-only metrics response. */
    record MetricsResponse(long totalSocieties, long activeSocieties, long suspendedSocieties) {
    }

    @GetMapping
    MetricsResponse metrics() {
        PlatformMetricsView m = administrationService.platformMetrics();
        return new MetricsResponse(m.totalSocieties(), m.activeSocieties(), m.suspendedSocieties());
    }
}
