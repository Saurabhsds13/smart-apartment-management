package com.societix.reporting.internal;

import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.YearMonth;
import java.time.ZoneId;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.societix.authorization.api.Actor;
import com.societix.authorization.api.AuthorizationService;
import com.societix.authorization.api.CurrentActor;
import com.societix.authorization.api.Permission;
import com.societix.billing.api.FinancialReportSource;
import com.societix.billing.api.FinancialReportTotals;
import com.societix.common.api.ValidationException;
import com.societix.facilitybooking.api.BookingReportSource;
import com.societix.maintenance.api.MaintenanceReportSource;
import com.societix.reporting.api.FinancialReportView;
import com.societix.reporting.api.OperationalReportView;
import com.societix.reporting.api.ReportService;
import com.societix.visitor.api.VisitorReportSource;

/**
 * Default {@link ReportService} (task 31.1; Req 14.1-14.6).
 *
 * <p>Order of operations in each method: resolve and authorize the actor
 * ({@code REPORT_GENERATE}), then compose the per-domain report sources. Authorizing once here —
 * not reusing the user-facing dues-view/log-view read models — is what lets an Auditor generate a
 * report (the Auditor holds {@code REPORT_GENERATE} but not those view grants).
 *
 * <p>Each method runs in a single {@code readOnly} transaction; every source call joins it
 * (propagation {@code REQUIRED}) and each source arms tenant isolation from the same server-derived
 * {@code TenantContext}, so the report reflects only the current Society (Req 14.1, 14.4) and no
 * source can touch another Society. Nothing is written, so generating a report is a pure read and
 * records no audit entry (Req 14.3). If any source throws, the exception propagates out of the
 * single transaction and no partial report is returned (Req 14.6).
 */
@Service
class DefaultReportService implements ReportService {

    /** Business dates (the operational report's range) are Indian Standard Time (Req 23.1). */
    static final ZoneId BUSINESS_ZONE = ZoneId.of("Asia/Kolkata");

    private final AuthorizationService authorization;
    private final CurrentActor currentActor;
    private final FinancialReportSource financialSource;
    private final MaintenanceReportSource maintenanceSource;
    private final VisitorReportSource visitorSource;
    private final BookingReportSource bookingSource;

    DefaultReportService(AuthorizationService authorization,
                         CurrentActor currentActor,
                         FinancialReportSource financialSource,
                         MaintenanceReportSource maintenanceSource,
                         VisitorReportSource visitorSource,
                         BookingReportSource bookingSource) {
        this.authorization = authorization;
        this.currentActor = currentActor;
        this.financialSource = financialSource;
        this.maintenanceSource = maintenanceSource;
        this.visitorSource = visitorSource;
        this.bookingSource = bookingSource;
    }

    @Override
    @Transactional(readOnly = true)
    public FinancialReportView financialReport(YearMonth period) {
        authorize();
        FinancialReportTotals totals = financialSource.financialTotals(period);
        return new FinancialReportView(
                period == null ? null : period.toString(),
                totals.flatCount(),
                totals.totalInvoiced(),
                totals.totalPaid(),
                totals.totalOutstanding(),
                totals.rows());
    }

    @Override
    @Transactional(readOnly = true)
    public OperationalReportView operationalReport(LocalDate from, LocalDate to) {
        authorize();
        if (from == null || to == null) {
            throw new ValidationException("range", "required", "A from and to date are required.");
        }
        if (to.isBefore(from)) {
            throw new ValidationException("range", "order", "The end date must not be before the start date.");
        }
        // Inclusive IST calendar range -> half-open instant window [start of from, start of to+1).
        OffsetDateTime start = from.atStartOfDay(BUSINESS_ZONE).toOffsetDateTime();
        OffsetDateTime end = to.plusDays(1).atStartOfDay(BUSINESS_ZONE).toOffsetDateTime();
        return new OperationalReportView(
                from,
                to,
                maintenanceSource.countByStatus(),
                visitorSource.countEntriesBetween(start, end),
                bookingSource.countByStatus(start, end));
    }

    private void authorize() {
        Actor actor = currentActor.require();
        authorization.checkPermission(actor, Permission.REPORT_GENERATE);
    }
}
