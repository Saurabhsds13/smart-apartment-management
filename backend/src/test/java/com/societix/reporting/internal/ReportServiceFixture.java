package com.societix.reporting.internal;

import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import com.societix.authorization.api.Actor;
import com.societix.authorization.api.CurrentActor;
import com.societix.authorization.internal.AuthorizationServiceImpl;
import com.societix.billing.api.FinancialReportRow;
import com.societix.billing.api.FinancialReportSource;
import com.societix.billing.api.FinancialReportTotals;
import com.societix.common.api.Money;
import com.societix.facilitybooking.api.BookingReportSource;
import com.societix.facilitybooking.api.BookingStatus;
import com.societix.identity.api.MembershipRole;
import com.societix.maintenance.api.MaintenanceReportSource;
import com.societix.maintenance.api.MaintenanceStatus;
import com.societix.visitor.api.VisitorReportSource;

/**
 * Builds a {@link DefaultReportService} over the REAL authorization service and Permission Matrix,
 * a controllable actor, and in-memory report sources that record how they were called. The sources
 * are strictly read-only and expose no write, so the fixture also proves (by construction and by
 * the recorded calls) that generating a report performs no state change — there is no audit or
 * business-write collaborator to invoke.
 */
final class ReportServiceFixture {

    static final UUID SOCIETY_A = UUID.randomUUID();
    static final UUID SOCIETY_B = UUID.randomUUID();

    final DefaultReportService service;

    private Actor actor;

    /** Financial figures per society; each row's outstanding is computed to keep the identity. */
    final Map<UUID, List<Row>> financialBySociety = new HashMap<>();
    /** Maintenance counts per society. */
    final Map<UUID, Map<MaintenanceStatus, Long>> maintenanceBySociety = new HashMap<>();
    /** Visitor counts per society. */
    final Map<UUID, Long> visitorsBySociety = new HashMap<>();
    /** Booking counts per society. */
    final Map<UUID, Map<BookingStatus, Long>> bookingsBySociety = new HashMap<>();

    // Call recorders (prove read-only, correct scoping arguments).
    YearMonth lastFinancialPeriod;
    int financialCalls;
    OffsetDateTime lastVisitorFrom;
    OffsetDateTime lastVisitorTo;
    OffsetDateTime lastBookingFrom;
    OffsetDateTime lastBookingTo;

    record Row(UUID flatId, String flat, String building, String invoiced, String paid) {
    }

    ReportServiceFixture(MembershipRole role) {
        actingAs(role);
        CurrentActor current = () -> actor;

        FinancialReportSource financial = period -> {
            lastFinancialPeriod = period;
            financialCalls++;
            UUID society = actor.societyId().orElseThrow();
            List<Row> src = financialBySociety.getOrDefault(society, List.of());
            List<FinancialReportRow> rows = new ArrayList<>(src.size());
            for (Row r : src) {
                BigDecimal invoiced = new BigDecimal(r.invoiced());
                BigDecimal paid = new BigDecimal(r.paid());
                BigDecimal outstanding = invoiced.subtract(paid).max(Money.ZERO).setScale(Money.SCALE);
                rows.add(new FinancialReportRow(r.flatId(), r.flat(), r.building(),
                        invoiced.setScale(Money.SCALE), paid.setScale(Money.SCALE), outstanding, 1L));
            }
            BigDecimal ti = Money.sumLines(rows.stream().map(FinancialReportRow::invoiced).toList());
            BigDecimal tp = Money.sumLines(rows.stream().map(FinancialReportRow::paid).toList());
            BigDecimal to = Money.sumLines(rows.stream().map(FinancialReportRow::outstanding).toList());
            return new FinancialReportTotals(rows.size(), ti, tp, to, rows);
        };

        MaintenanceReportSource maintenance = () -> {
            UUID society = actor.societyId().orElseThrow();
            Map<MaintenanceStatus, Long> out = new EnumMap<>(MaintenanceStatus.class);
            for (MaintenanceStatus s : MaintenanceStatus.values()) {
                out.put(s, 0L);
            }
            out.putAll(maintenanceBySociety.getOrDefault(society, Map.of()));
            return Map.copyOf(out);
        };

        VisitorReportSource visitor = (from, to) -> {
            lastVisitorFrom = from;
            lastVisitorTo = to;
            return visitorsBySociety.getOrDefault(actor.societyId().orElseThrow(), 0L);
        };

        BookingReportSource booking = (from, to) -> {
            lastBookingFrom = from;
            lastBookingTo = to;
            UUID society = actor.societyId().orElseThrow();
            Map<BookingStatus, Long> out = new EnumMap<>(BookingStatus.class);
            for (BookingStatus s : BookingStatus.values()) {
                out.put(s, 0L);
            }
            out.putAll(bookingsBySociety.getOrDefault(society, Map.of()));
            return Map.copyOf(out);
        };

        service = new DefaultReportService(new AuthorizationServiceImpl(), current,
                financial, maintenance, visitor, booking);
    }

    ReportServiceFixture actingAs(MembershipRole role) {
        return actingAs(role, SOCIETY_A);
    }

    ReportServiceFixture actingAs(MembershipRole role, UUID society) {
        this.actor = new Actor(UUID.randomUUID(), Set.of(role), Optional.of(society), Set.of(), false);
        return this;
    }

    /** A Platform_Admin acting at platform scope (no owning society). */
    ReportServiceFixture actingAsPlatformAdmin() {
        this.actor = new Actor(UUID.randomUUID(), Set.of(), Optional.empty(), Set.of(), true);
        return this;
    }

    void financialRows(UUID society, Row... rows) {
        financialBySociety.put(society, List.of(rows));
    }

    void maintenance(UUID society, Map<MaintenanceStatus, Long> counts) {
        maintenanceBySociety.put(society, counts);
    }

    void visitors(UUID society, long count) {
        visitorsBySociety.put(society, count);
    }

    void bookings(UUID society, Map<BookingStatus, Long> counts) {
        bookingsBySociety.put(society, counts);
    }
}
