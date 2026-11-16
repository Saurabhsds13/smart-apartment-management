package com.societix.billing.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;

import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.time.YearMonth;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Predicate;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;

import com.societix.billing.api.FinancialReportRow;
import com.societix.billing.api.FinancialReportTotals;
import com.societix.billing.api.InvoiceStatus;
import com.societix.billing.api.PaidAmountProvider;
import com.societix.societyproperty.api.FlatView;
import com.societix.societyproperty.api.PropertyStructureService;
import com.societix.tenancy.api.TenantContext;
import com.societix.tenancy.api.TenantDataScope;

/**
 * Unit tests for the financial report source (task 31.1; Req 14.1, 14.2, 14.5): exact paisa
 * reconciliation to invoices/receipts, zero-state, and tenant isolation. The invoice-store and the
 * repository aggregate are emulated exactly as in {@link CollectionStatusFixture}.
 */
@SuppressWarnings("unchecked")
class FinancialReportSourceImplTest {

    private static final UUID SOCIETY_A = UUID.randomUUID();
    private static final UUID SOCIETY_B = UUID.randomUUID();
    private static final YearMonth APRIL = YearMonth.of(2025, 4);
    private static final YearMonth MAY = YearMonth.of(2025, 5);

    private final Map<UUID, Invoice> invoiceStore = new LinkedHashMap<>();
    private final Map<UUID, FlatView> flats = new LinkedHashMap<>();
    private final Map<UUID, UUID> flatSociety = new java.util.HashMap<>();
    private Map<UUID, BigDecimal> paid;
    private UUID currentSociety = SOCIETY_A;
    private final FinancialReportSourceImpl source;

    FinancialReportSourceImplTest() {
        TenantContext tenant = mock(TenantContext.class);
        lenient().when(tenant.currentSocietyId()).thenAnswer(i -> currentSociety);
        TenantDataScope scope = () -> { };

        InvoiceRepository invoices = mock(InvoiceRepository.class);
        lenient().when(invoices.sumTotalsByFlatAndStatus(any())).thenAnswer(i ->
                aggregate(inv -> inv.getSocietyId().equals(i.getArgument(0))));
        lenient().when(invoices.sumTotalsByFlatAndStatusForPeriod(any(), anyString())).thenAnswer(i ->
                aggregate(inv -> inv.getSocietyId().equals(i.getArgument(0))
                        && inv.getBillingPeriod().toString().equals(i.getArgument(1))));

        PropertyStructureService properties = mock(PropertyStructureService.class);
        lenient().when(properties.listAllFlats()).thenAnswer(i -> flats.values().stream()
                .filter(f -> flatSociety.get(f.id()).equals(currentSociety)).toList());

        PaidAmountProvider provider = (societyId, period, flatIds) -> paid;
        ObjectProvider<PaidAmountProvider> providers = mock(ObjectProvider.class);
        lenient().when(providers.getIfAvailable()).thenAnswer(i -> paid == null ? null : provider);

        source = new FinancialReportSourceImpl(invoices, properties, providers, scope, tenant);
    }

    private List<FlatInvoiceTotal> aggregate(Predicate<Invoice> filter) {
        Map<String, FlatInvoiceTotal> groups = new LinkedHashMap<>();
        for (Invoice inv : invoiceStore.values()) {
            if (!filter.test(inv)) {
                continue;
            }
            String status = inv.getStatus().code();
            groups.merge(inv.getFlatId() + "|" + status,
                    new FlatInvoiceTotal(inv.getFlatId(), status, 1L, inv.getTotal()),
                    (a, b) -> new FlatInvoiceTotal(a.flatId(), a.status(), a.invoiceCount() + b.invoiceCount(),
                            a.total().add(b.total())));
        }
        return new ArrayList<>(groups.values());
    }

    private FlatView flat(UUID society, String building, String identifier) {
        FlatView f = new FlatView(UUID.randomUUID(), UUID.randomUUID(), building, identifier, 1, null);
        flats.put(f.id(), f);
        flatSociety.put(f.id(), society);
        return f;
    }

    private Invoice invoice(FlatView flat, YearMonth period, String total) {
        Invoice inv = new Invoice(flatSociety.get(flat.id()), flat.id(), period, new BigDecimal(total), "{}",
                UUID.randomUUID(), OffsetDateTime.of(2025, 6, 1, 0, 0, 0, 0, ZoneOffset.UTC));
        invoiceStore.put(inv.getId(), inv);
        return inv;
    }

    private static BigDecimal m(String s) {
        return new BigDecimal(s);
    }

    private static FinancialReportRow row(FinancialReportTotals t, FlatView f) {
        return t.rows().stream().filter(r -> r.flatId().equals(f.id())).findFirst().orElseThrow();
    }

    @Test
    @DisplayName("per-flat and society totals reconcile exactly: invoiced - paid == outstanding")
    void reconciliationIdentity() {
        FlatView a = flat(SOCIETY_A, "Tower A", "A-101");
        FlatView b = flat(SOCIETY_A, "Tower A", "A-102");
        invoice(a, APRIL, "1000.10");
        invoice(a, MAY, "2000.25");
        invoice(b, APRIL, "800.50");
        paid = Map.of(a.id(), m("250.25"), b.id(), m("800.50"));

        FinancialReportTotals t = source.financialTotals(null);

        FinancialReportRow ra = row(t, a);
        assertThat(ra.invoiced()).isEqualTo(m("3000.35"));
        assertThat(ra.paid()).isEqualTo(m("250.25"));
        assertThat(ra.outstanding()).isEqualTo(m("2750.10"));
        assertThat(ra.invoiced().subtract(ra.paid())).isEqualTo(ra.outstanding());
        assertThat(ra.invoiceCount()).isEqualTo(2);

        // Society totals == exact sum of the per-flat rows.
        assertThat(t.totalInvoiced()).isEqualTo(m("3800.85"));
        assertThat(t.totalPaid()).isEqualTo(m("1050.75"));
        assertThat(t.totalOutstanding()).isEqualTo(m("2750.10"));
        assertThat(t.totalInvoiced()).isEqualTo(
                t.rows().stream().map(FinancialReportRow::invoiced).reduce(BigDecimal.ZERO, BigDecimal::add));
        assertThat(t.totalInvoiced().subtract(t.totalPaid())).isEqualTo(t.totalOutstanding());
    }

    @Test
    @DisplayName("a period filter reconciles to that period's invoices only")
    void periodScoped() {
        FlatView a = flat(SOCIETY_A, "Tower A", "A-101");
        invoice(a, APRIL, "1000.10");
        invoice(a, MAY, "2000.25");

        FinancialReportTotals t = source.financialTotals(APRIL);
        assertThat(row(t, a).invoiced()).isEqualTo(m("1000.10"));
        assertThat(t.totalInvoiced()).isEqualTo(m("1000.10"));
    }

    @Test
    @DisplayName("void invoices are never counted as invoiced")
    void voidExcluded() {
        FlatView a = flat(SOCIETY_A, "Tower A", "A-101");
        invoice(a, APRIL, "500.00");
        CollectionStatusFixture.setStatus(invoice(a, MAY, "700.00"), InvoiceStatus.VOID);

        FinancialReportTotals t = source.financialTotals(null);
        assertThat(row(t, a).invoiced()).isEqualTo(m("500.00"));
        assertThat(row(t, a).invoiceCount()).isEqualTo(1);
        assertThat(t.totalInvoiced()).isEqualTo(m("500.00"));
    }

    @Test
    @DisplayName("zero-state: no invoices yields zero totals and zero rows, not an error")
    void zeroState() {
        FlatView a = flat(SOCIETY_A, "Tower A", "A-101"); // a flat, but no invoices

        FinancialReportTotals t = source.financialTotals(APRIL);
        assertThat(t.flatCount()).isEqualTo(1);
        assertThat(row(t, a).invoiced()).isEqualTo(m("0.00"));
        assertThat(row(t, a).outstanding()).isEqualTo(m("0.00"));
        assertThat(t.totalInvoiced()).isEqualTo(m("0.00"));
        assertThat(t.totalPaid()).isEqualTo(m("0.00"));
        assertThat(t.totalOutstanding()).isEqualTo(m("0.00"));

        // A society with no flats at all is also zeros, never an error.
        currentSociety = SOCIETY_B;
        FinancialReportTotals empty = source.financialTotals(null);
        assertThat(empty.flatCount()).isZero();
        assertThat(empty.rows()).isEmpty();
        assertThat(empty.totalInvoiced()).isEqualTo(m("0.00"));
    }

    @Test
    @DisplayName("another society's flats and invoices are never visible or counted")
    void tenantIsolation() {
        FlatView a = flat(SOCIETY_A, "Tower A", "A-101");
        FlatView x = flat(SOCIETY_B, "Tower X", "X-1");
        invoice(a, APRIL, "100.00");
        invoice(x, APRIL, "999.00");

        currentSociety = SOCIETY_A;
        FinancialReportTotals ta = source.financialTotals(APRIL);
        assertThat(ta.rows()).extracting(FinancialReportRow::flatId).containsExactly(a.id());
        assertThat(ta.totalInvoiced()).isEqualTo(m("100.00"));

        currentSociety = SOCIETY_B;
        FinancialReportTotals tb = source.financialTotals(APRIL);
        assertThat(tb.rows()).extracting(FinancialReportRow::flatId).containsExactly(x.id());
        assertThat(tb.totalInvoiced()).isEqualTo(m("999.00"));
    }

    @Test
    @DisplayName("an invalid provider amount is rejected rather than silently rounded")
    void invalidProviderAmount() {
        FlatView a = flat(SOCIETY_A, "Tower A", "A-101");
        invoice(a, APRIL, "10.00");
        paid = Map.of(a.id(), m("1.005"));
        assertThatThrownBy(() -> source.financialTotals(APRIL)).isInstanceOf(IllegalStateException.class);
    }
}
