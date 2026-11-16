package com.societix.visitor.internal;

import java.time.OffsetDateTime;
import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.societix.tenancy.api.TenantContext;
import com.societix.tenancy.api.TenantDataScope;
import com.societix.visitor.api.VisitorReportSource;

/**
 * Default {@link VisitorReportSource} (task 31.1; Req 14.1, 14.5).
 *
 * <p>Arms tenant isolation, then counts the server-derived Society's visitor records whose entry
 * time is in {@code [from, to)} in the database. Performs no permission check of its own (the
 * reporting module authorizes {@code REPORT_GENERATE}).
 */
@Service
class VisitorReportSourceImpl implements VisitorReportSource {

    private final VisitorRecordRepository records;
    private final TenantDataScope tenantDataScope;
    private final TenantContext tenantContext;

    VisitorReportSourceImpl(VisitorRecordRepository records,
                            TenantDataScope tenantDataScope,
                            TenantContext tenantContext) {
        this.records = records;
        this.tenantDataScope = tenantDataScope;
        this.tenantContext = tenantContext;
    }

    @Override
    @Transactional(readOnly = true)
    public long countEntriesBetween(OffsetDateTime from, OffsetDateTime to) {
        tenantDataScope.activate();
        UUID societyId = tenantContext.currentSocietyId();
        return records.countByEntryBetween(societyId, from, to);
    }
}
