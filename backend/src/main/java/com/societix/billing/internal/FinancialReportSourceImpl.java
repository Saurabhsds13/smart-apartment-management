package com.societix.billing.internal;

import java.math.BigDecimal;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.societix.billing.api.FinancialReportRow;
import com.societix.billing.api.FinancialReportSource;
import com.societix.billing.api.FinancialReportTotals;
import com.societix.billing.api.InvoiceStatus;
import com.societix.billing.api.PaidAmountProvider;
import com.societix.common.api.Money;
import com.societix.societyproperty.api.FlatView;
import com.societix.societyproperty.api.PropertyStructureService;
import com.societix.tenancy.api.TenantContext;
import com.societix.tenancy.api.TenantDataScope;

/**
 * Default {@link FinancialReportSource} (task 31.1; Req 14.1, 14.2, 14.5).
 *
 * <p>This is the financial read model behind the reporting module. It intentionally mirrors the
 * aggregation of {@link CollectionStatusServiceImpl} — same tenant-scoped invoice aggregate query
 * ({@link InvoiceRepository#sumTotalsByFlatAndStatus}/{@code ...ForPeriod}, void excluded) and the
 * same optional {@link PaidAmountProvider} SPI for paid amounts — but, as a report source, it does
 * <em>no</em> permission check of its own (the reporting module authorizes {@code REPORT_GENERATE}
 * first). That separation is what lets an Auditor, who holds {@code REPORT_GENERATE} but not
 * {@code DUES_VIEW}, generate a report while the dues-view read model still fails closed for them.
 *
 * <p>Arithmetic is exact at scale 2 ({@link Money#sumLines}); {@code outstanding = invoiced - paid}
 * floored at zero (the floor only guards a provider contract violation — paid never exceeds
 * invoiced, Req 9.5, 9.6). Society totals are the exact sums of the per-flat rows, so the
 * reconciliation identity {@code invoiced - paid == outstanding} holds per row and in aggregate.
 */
@Service
class FinancialReportSourceImpl implements FinancialReportSource {

    private static final Comparator<FlatView> FLAT_ORDER = Comparator
            .comparing((FlatView f) -> nullSafe(f.buildingName()), String.CASE_INSENSITIVE_ORDER)
            .thenComparing(f -> nullSafe(f.identifier()), String.CASE_INSENSITIVE_ORDER)
            .thenComparing(f -> f.id().toString());

    private final InvoiceRepository invoices;
    private final PropertyStructureService properties;
    private final ObjectProvider<PaidAmountProvider> paidAmounts;
    private final TenantDataScope tenantDataScope;
    private final TenantContext tenantContext;

    FinancialReportSourceImpl(
            InvoiceRepository invoices,
            PropertyStructureService properties,
            ObjectProvider<PaidAmountProvider> paidAmounts,
            TenantDataScope tenantDataScope,
            TenantContext tenantContext) {
        this.invoices = invoices;
        this.properties = properties;
        this.paidAmounts = paidAmounts;
        this.tenantDataScope = tenantDataScope;
        this.tenantContext = tenantContext;
    }

    @Override
    @Transactional(readOnly = true)
    public FinancialReportTotals financialTotals(YearMonth period) {
        tenantDataScope.activate();
        UUID societyId = tenantContext.currentSocietyId();
        String periodText = period == null ? null : period.toString();

        List<FlatView> flats = new ArrayList<>(properties.listAllFlats());
        flats.sort(FLAT_ORDER);
        if (flats.isEmpty()) {
            return new FinancialReportTotals(0, Money.ZERO, Money.ZERO, Money.ZERO, List.of());
        }

        // Invoiced: one aggregate query over the Tenant_Context, void rows dropped here.
        List<FlatInvoiceTotal> aggregates = periodText == null
                ? invoices.sumTotalsByFlatAndStatus(societyId)
                : invoices.sumTotalsByFlatAndStatusForPeriod(societyId, periodText);
        Map<UUID, List<BigDecimal>> invoicedParts = new HashMap<>();
        Map<UUID, Long> counts = new HashMap<>();
        for (FlatInvoiceTotal row : aggregates) {
            if (InvoiceStatus.VOID.code().equals(row.status())) {
                continue;
            }
            invoicedParts.computeIfAbsent(row.flatId(), k -> new ArrayList<>())
                    .add(row.total() == null ? Money.ZERO : row.total());
            counts.merge(row.flatId(), row.invoiceCount() == null ? 0L : row.invoiceCount(), Long::sum);
        }

        // Paid: from the payments module when present, otherwise zero.
        Set<UUID> flatIds = new LinkedHashSet<>();
        flats.forEach(f -> flatIds.add(f.id()));
        PaidAmountProvider provider = paidAmounts.getIfAvailable();
        Map<UUID, BigDecimal> paidByFlat = provider == null ? Map.of()
                : provider.paidByFlat(societyId, period, Set.copyOf(flatIds));

        List<FinancialReportRow> rows = new ArrayList<>(flats.size());
        for (FlatView f : flats) {
            BigDecimal invoiced = Money.sumLines(invoicedParts.getOrDefault(f.id(), List.of()));
            BigDecimal paid = paid(paidByFlat == null ? null : paidByFlat.get(f.id()));
            BigDecimal outstanding = invoiced.subtract(paid).max(Money.ZERO).setScale(Money.SCALE);
            long count = counts.getOrDefault(f.id(), 0L);
            rows.add(new FinancialReportRow(f.id(), f.identifier(), f.buildingName(),
                    invoiced, paid, outstanding, count));
        }

        BigDecimal totalInvoiced = Money.sumLines(rows.stream().map(FinancialReportRow::invoiced).toList());
        BigDecimal totalPaid = Money.sumLines(rows.stream().map(FinancialReportRow::paid).toList());
        BigDecimal totalOutstanding = Money.sumLines(rows.stream().map(FinancialReportRow::outstanding).toList());

        return new FinancialReportTotals(rows.size(), totalInvoiced, totalPaid, totalOutstanding, rows);
    }

    /** Validates a provider value: absent means zero; otherwise a non-negative whole paisa amount. */
    private static BigDecimal paid(BigDecimal value) {
        if (value == null) {
            return Money.ZERO;
        }
        if (value.signum() < 0 || !Money.isWholePaisa(value)) {
            throw new IllegalStateException("PaidAmountProvider returned an invalid amount: " + value);
        }
        return value.setScale(Money.SCALE);
    }

    private static String nullSafe(String s) {
        return s == null ? "" : s;
    }
}
