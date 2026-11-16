package com.societix.maintenance.internal;

import java.util.EnumMap;
import java.util.Map;
import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.societix.maintenance.api.MaintenanceReportSource;
import com.societix.maintenance.api.MaintenanceStatus;
import com.societix.maintenance.internal.MaintenanceRequestRepository.StatusCount;
import com.societix.tenancy.api.TenantContext;
import com.societix.tenancy.api.TenantDataScope;

/**
 * Default {@link MaintenanceReportSource} (task 31.1; Req 14.1, 14.5).
 *
 * <p>Arms tenant isolation, then counts requests per status in the database for the server-derived
 * Society. Performs no permission check of its own (the reporting module authorizes
 * {@code REPORT_GENERATE}). Every {@link MaintenanceStatus} is present in the result, defaulting to
 * zero, so an empty tenant yields all-zero counts rather than an error.
 */
@Service
class MaintenanceReportSourceImpl implements MaintenanceReportSource {

    private final MaintenanceRequestRepository requests;
    private final TenantDataScope tenantDataScope;
    private final TenantContext tenantContext;

    MaintenanceReportSourceImpl(MaintenanceRequestRepository requests,
                                TenantDataScope tenantDataScope,
                                TenantContext tenantContext) {
        this.requests = requests;
        this.tenantDataScope = tenantDataScope;
        this.tenantContext = tenantContext;
    }

    @Override
    @Transactional(readOnly = true)
    public Map<MaintenanceStatus, Long> countByStatus() {
        tenantDataScope.activate();
        UUID societyId = tenantContext.currentSocietyId();
        Map<MaintenanceStatus, Long> counts = new EnumMap<>(MaintenanceStatus.class);
        for (MaintenanceStatus status : MaintenanceStatus.values()) {
            counts.put(status, 0L);
        }
        for (StatusCount<MaintenanceStatus> row : requests.countByStatus(societyId)) {
            counts.put(row.getStatus(), row.getTotal());
        }
        return Map.copyOf(counts);
    }
}
