package com.societix.billing.internal;

import static com.societix.billing.internal.InvoiceFixture.SOCIETY_A;
import static com.societix.billing.internal.InvoiceFixture.SOCIETY_B;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import com.societix.audit.api.AuditEntry;
import com.societix.authorization.api.AuthorizationException;
import com.societix.billing.api.ComputationType;
import com.societix.billing.api.DiscountType;
import com.societix.billing.api.InvoiceLineType;
import com.societix.billing.api.InvoiceLineView;
import com.societix.billing.api.InvoiceRunResult;
import com.societix.billing.api.InvoiceStatus;
import com.societix.billing.api.InvoiceSummaryView;
import com.societix.billing.api.InvoiceView;
import com.societix.common.api.ConflictException;
import com.societix.common.api.NotFoundException;
import com.societix.common.api.PageResponse;
import com.societix.common.api.ValidationException;
import com.societix.identity.api.MembershipRole;
import com.societix.societyproperty.api.FlatView;

/** Focused unit tests for invoice generation and reads (task 23.2; Req 8.5, 8.6, 8.9, 8.10, 22.5). */
class InvoiceServiceImplTest {

    private static final YearMonth APRIL = YearMonth.of(2025, 4);
    private static final LocalDate JAN_1 = LocalDate.of(2025, 1, 1);

    private final InvoiceFixture fx = new InvoiceFixture(MembershipRole.ACCOUNTANT);

    @Test
    @DisplayName("a run creates one invoice per flat with lines, snapshot and audit in the same call")
    void generatesOneInvoicePerFlat() {
        FlatView a = fx.flat(SOCIETY_A, "A-101", "1234.50");
        FlatView b = fx.flat(SOCIETY_A, "A-102", "812.25");
        fx.flat(SOCIETY_B, "X-1", "500"); // another society's flat is never billed
        ChargeRule maint = fx.rule(SOCIETY_A, "Maintenance");
        ChargeRuleVersion mv = fx.version(maint, ComputationType.AREA_BASED, "2.75", JAN_1,
                DiscountType.PERCENT, "10.00", null);
        fx.version(fx.rule(SOCIETY_A, "Water"), ComputationType.FIXED_PER_UNIT, "300.00", JAN_1);

        InvoiceRunResult result = fx.service.generateForPeriod(APRIL);

        assertThat(result.outcome()).isEqualTo(InvoiceRunResult.Outcome.GENERATED);
        assertThat(result.billingPeriod()).isEqualTo("2025-04");
        assertThat(result.flatCount()).isEqualTo(2);
        assertThat(result.invoiceCount()).isEqualTo(2);
        assertThat(result.skippedFlats()).isEmpty();
        assertThat(fx.invoiceStore.values()).extracting(Invoice::getFlatId).containsExactlyInAnyOrder(a.id(), b.id());
        assertThat(fx.invoiceStore.values()).allSatisfy(inv -> {
            assertThat(inv.getSocietyId()).isEqualTo(SOCIETY_A);
            assertThat(inv.getStatus()).isEqualTo(InvoiceStatus.ISSUED);
            assertThat(inv.getRuleSnapshot()).contains(mv.getId().toString());
        });
        // A: 3394.88 - 339.49 + 300.00 = 3355.39 ; B: 2233.69 - 223.37 + 300.00 = 2310.32
        assertThat(result.totalAmount()).isEqualTo(new BigDecimal("5665.71"));
        assertThat(fx.lineStore).hasSize(6);
        assertThat(fx.lineStore.values()).allSatisfy(l -> assertThat(l.getSocietyId()).isEqualTo(SOCIETY_A));

        ArgumentCaptor<AuditEntry> audits = ArgumentCaptor.forClass(AuditEntry.class);
        verify(fx.audit, times(3)).record(audits.capture());
        assertThat(audits.getAllValues()).extracting(AuditEntry::action)
                .containsExactly("INVOICE_GENERATED", "INVOICE_GENERATED", "INVOICE_RUN_COMPLETED");
    }

    @Test
    @DisplayName("stored invoice totals reconcile exactly with their stored lines")
    void storedTotalsReconcile() {
        fx.flat(SOCIETY_A, "A-101", "1000.15");
        fx.flat(SOCIETY_A, "A-102", "777.77");
        fx.flat(SOCIETY_A, "A-103", "333.33");
        fx.version(fx.rule(SOCIETY_A, "Corpus"), ComputationType.EQUAL_PER_UNIT, "1000.00", JAN_1);
        fx.version(fx.rule(SOCIETY_A, "Maintenance"), ComputationType.AREA_BASED, "3.33", JAN_1,
                DiscountType.FIXED, "25.00", "-12.34");

        fx.service.generateForPeriod(APRIL);

        for (Invoice inv : fx.invoiceStore.values()) {
            InvoiceView view = fx.service.getInvoice(inv.getId());
            BigDecimal signed = view.lines().stream()
                    .map(l -> l.lineType().signed(l.amount()))
                    .reduce(BigDecimal.ZERO, BigDecimal::add);
            assertThat(view.total()).isEqualTo(signed.setScale(2));
            assertThat(view.lines()).allSatisfy(l -> assertThat(l.amount().signum()).isGreaterThanOrEqualTo(0));
        }
    }

    @Test
    @DisplayName("the version in effect on the first day of the period is used")
    void selectsVersionInEffect() {
        fx.flat(SOCIETY_A, "A-101", null);
        ChargeRule r = fx.rule(SOCIETY_A, "Maintenance");
        fx.version(r, ComputationType.FIXED_PER_UNIT, "1000.00", JAN_1);
        fx.version(r, ComputationType.FIXED_PER_UNIT, "1200.00", LocalDate.of(2025, 4, 15));

        assertThat(fx.service.generateForPeriod(APRIL).totalAmount()).isEqualTo(new BigDecimal("1000.00"));
        assertThat(fx.service.generateForPeriod(YearMonth.of(2025, 5)).totalAmount())
                .isEqualTo(new BigDecimal("1200.00"));
    }

    @Test
    @DisplayName("inactive rules are not billed; with nothing applicable no invoice is created")
    void noApplicableFlats() {
        FlatView a = fx.flat(SOCIETY_A, "A-101", null);
        ChargeRule r = fx.rule(SOCIETY_A, "Old levy");
        fx.version(r, ComputationType.FIXED_PER_UNIT, "500.00", JAN_1);
        r.update("Old levy", false);

        InvoiceRunResult result = fx.service.generateForPeriod(APRIL);

        assertThat(result.outcome()).isEqualTo(InvoiceRunResult.Outcome.NO_APPLICABLE_FLATS);
        assertThat(result.invoiceCount()).isZero();
        assertThat(result.totalAmount()).isEqualTo(new BigDecimal("0.00"));
        assertThat(result.skippedFlats()).singleElement().satisfies(s -> {
            assertThat(s.flatId()).isEqualTo(a.id());
            assertThat(s.flatIdentifier()).isEqualTo("A-101");
            assertThat(s.reason()).isEqualTo(InvoiceRunResult.SkipReason.NO_CHARGE_RULE_IN_EFFECT);
        });
        assertThat(fx.invoiceStore).isEmpty();
        assertThat(fx.lineStore).isEmpty();
    }

    @Test
    @DisplayName("a Society without flats creates nothing and reports no applicable flats")
    void zeroFlats() {
        fx.version(fx.rule(SOCIETY_A, "Water"), ComputationType.FIXED_PER_UNIT, "300.00", JAN_1);

        InvoiceRunResult result = fx.service.generateForPeriod(APRIL);

        assertThat(result.outcome()).isEqualTo(InvoiceRunResult.Outcome.NO_APPLICABLE_FLATS);
        assertThat(result.flatCount()).isZero();
        assertThat(result.skippedFlats()).isEmpty();
        assertThat(fx.invoiceStore).isEmpty();
    }

    @Test
    @DisplayName("a second run for a billed period is a conflict and leaves existing invoices unchanged")
    void duplicateRunRejectedByUniqueConstraint() {
        fx.flat(SOCIETY_A, "A-101", null);
        fx.version(fx.rule(SOCIETY_A, "Water"), ComputationType.FIXED_PER_UNIT, "300.00", JAN_1);
        fx.service.generateForPeriod(APRIL);
        Map<java.util.UUID, Invoice> before = Map.copyOf(fx.invoiceStore);

        assertThatThrownBy(() -> fx.service.generateForPeriod(APRIL)).isInstanceOf(ConflictException.class);
        assertThat(fx.invoiceStore).isEqualTo(before);
        assertThat(fx.lineStore).hasSize(1);
    }

    @Test
    @DisplayName("a flat without area under an area-based rule rejects the run; nothing is stored")
    void missingAreaRejected() {
        fx.flat(SOCIETY_A, "A-101", "900");
        fx.flat(SOCIETY_A, "A-102", null);
        fx.version(fx.rule(SOCIETY_A, "Maintenance"), ComputationType.AREA_BASED, "2.00", JAN_1);

        assertThatThrownBy(() -> fx.service.generateForPeriod(APRIL)).isInstanceOf(ValidationException.class);
        assertThat(fx.invoiceStore).isEmpty();
        verify(fx.audit, never()).record(any());
    }

    @Test
    @DisplayName("only roles with INVOICE_GENERATE may run invoicing; a missing period is invalid")
    void generationAuthorized() {
        fx.flat(SOCIETY_A, "A-101", null);
        fx.version(fx.rule(SOCIETY_A, "Water"), ComputationType.FIXED_PER_UNIT, "300.00", JAN_1);
        for (MembershipRole role : List.of(MembershipRole.OWNER, MembershipRole.FACILITY_MANAGER,
                MembershipRole.AUDITOR)) {
            fx.actingAs(role);
            assertThatThrownBy(() -> fx.service.generateForPeriod(APRIL)).isInstanceOf(AuthorizationException.class);
        }
        assertThat(fx.invoiceStore).isEmpty();

        fx.actingAs(MembershipRole.SOCIETY_ADMIN);
        assertThatThrownBy(() -> fx.service.generateForPeriod(null)).isInstanceOf(ValidationException.class);
        assertThat(fx.service.generateForPeriod(APRIL).invoiceCount()).isEqualTo(1);
    }

    @Test
    @DisplayName("get returns lines in order with their rule version and calc-input snapshot")
    void getInvoiceWithLines() {
        FlatView a = fx.flat(SOCIETY_A, "A-101", "1234.50");
        ChargeRuleVersion v = fx.version(fx.rule(SOCIETY_A, "Maintenance"), ComputationType.AREA_BASED, "2.75",
                JAN_1, null, null, "100.00");
        fx.service.generateForPeriod(APRIL);
        Invoice inv = fx.invoiceStore.values().iterator().next();

        InvoiceView view = fx.service.getInvoice(inv.getId());

        assertThat(view.flatId()).isEqualTo(a.id());
        assertThat(view.flatIdentifier()).isEqualTo("A-101");
        assertThat(view.billingPeriod()).isEqualTo("2025-04");
        assertThat(view.total()).isEqualTo(new BigDecimal("3494.88"));
        assertThat(view.lines()).extracting(InvoiceLineView::lineType)
                .containsExactly(InvoiceLineType.CHARGE, InvoiceLineType.ADJUSTMENT_INCREASE);
        assertThat(view.lines()).allSatisfy(l -> {
            assertThat(l.ruleVersionId()).isEqualTo(v.getId());
            assertThat(l.calcInput()).containsEntry("ruleVersionId", v.getId().toString());
        });
        assertThat(view.lines().get(0).calcInput()).containsEntry("areaSqFt", "1234.50")
                .containsEntry("ratePerSqFt", "2.75").containsEntry("lineAmount", "3394.88");
        assertThat(view.ruleSnapshot()).containsEntry("billingPeriod", "2025-04").containsKey("rules");
    }

    @Test
    @DisplayName("staff see every invoice (filterable); residents see only their flats; others are not-found")
    void readScoping() {
        FlatView a = fx.flat(SOCIETY_A, "A-101", null);
        FlatView b = fx.flat(SOCIETY_A, "A-102", null);
        fx.version(fx.rule(SOCIETY_A, "Water"), ComputationType.FIXED_PER_UNIT, "300.00", JAN_1);
        fx.service.generateForPeriod(APRIL);
        fx.service.generateForPeriod(YearMonth.of(2025, 5));

        PageResponse<InvoiceSummaryView> all = fx.service.listInvoices(null, null, 0, 20);
        assertThat(all.totalElements()).isEqualTo(4);
        assertThat(all.content().get(0).billingPeriod()).isEqualTo("2025-05"); // newest period first
        assertThat(fx.service.listInvoices(APRIL, null, 0, 20).totalElements()).isEqualTo(2);
        assertThat(fx.service.listInvoices(APRIL, b.id(), 0, 20).content())
                .singleElement().satisfies(s -> assertThat(s.flatIdentifier()).isEqualTo("A-102"));

        Invoice ofB = fx.invoiceStore.values().stream().filter(i -> i.getFlatId().equals(b.id())).findFirst()
                .orElseThrow();
        fx.actingAs(MembershipRole.OWNER);
        fx.residentOf(a.id());
        PageResponse<InvoiceSummaryView> mine = fx.service.listInvoices(null, null, 0, 20);
        assertThat(mine.content()).hasSize(2).allSatisfy(s -> assertThat(s.flatId()).isEqualTo(a.id()));
        assertThat(fx.service.listInvoices(null, b.id(), 0, 20).content()).isEmpty();
        assertThatThrownBy(() -> fx.service.getInvoice(ofB.getId())).isInstanceOf(NotFoundException.class);

        fx.actingAs(MembershipRole.SECURITY_GUARD);
        assertThatThrownBy(() -> fx.service.listInvoices(null, null, 0, 20))
                .isInstanceOf(AuthorizationException.class);
    }
}
