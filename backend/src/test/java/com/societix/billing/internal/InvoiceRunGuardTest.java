package com.societix.billing.internal;

import static com.societix.billing.internal.InvoiceFixture.SOCIETY_A;
import static com.societix.billing.internal.InvoiceFixture.SOCIETY_B;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import com.societix.audit.api.AuditEntry;
import com.societix.authorization.api.AuthorizationException;
import com.societix.billing.api.ComputationType;
import com.societix.billing.api.InvoiceLineView;
import com.societix.billing.api.InvoiceRunResult;
import com.societix.billing.api.InvoiceView;
import com.societix.common.api.ConflictException;
import com.societix.identity.api.MembershipRole;

/**
 * Run-level idempotency guard and no historical recalculation (task 23.3; Req 8.7, 8.8, 8.11, BR2,
 * BR12, Edge-ConcurrentInvoiceRuns). The real-database concurrency test is task 23.7; here the
 * advisory lock is observed through the fixture and a racing run is simulated by blinding the guard.
 */
class InvoiceRunGuardTest {

    private static final YearMonth APRIL = YearMonth.of(2025, 4);
    private static final YearMonth MAY = YearMonth.of(2025, 5);
    private static final LocalDate JAN_1 = LocalDate.of(2025, 1, 1);

    private final InvoiceFixture fx = new InvoiceFixture(MembershipRole.ACCOUNTANT);

    private ChargeRule billedSocietyA() {
        fx.flat(SOCIETY_A, "A-101", null);
        fx.flat(SOCIETY_A, "A-102", null);
        ChargeRule r = fx.rule(SOCIETY_A, "Maintenance");
        fx.version(r, ComputationType.FIXED_PER_UNIT, "1000.00", JAN_1);
        return r;
    }

    // ------------------------------------------------------------------ idempotency guard

    @Test
    @DisplayName("a duplicate run is rejected at run start: nothing written, nothing audited")
    void duplicateRunRejectedBeforeAnything() {
        billedSocietyA();
        fx.service.generateForPeriod(APRIL);
        Map<UUID, Invoice> invoicesBefore = Map.copyOf(fx.invoiceStore);
        Map<UUID, InvoiceLine> linesBefore = Map.copyOf(fx.lineStore);
        clearInvocations(fx.audit);

        assertThatThrownBy(() -> fx.service.generateForPeriod(APRIL))
                .isInstanceOf(ConflictException.class)
                .hasMessage(InvoiceServiceImpl.ALREADY_EXISTS);

        assertThat(fx.invoiceStore).isEqualTo(invoicesBefore);
        assertThat(fx.lineStore).isEqualTo(linesBefore);
        verify(fx.audit, never()).record(any());
        // Both runs serialized on the same (Society, period) lock.
        assertThat(fx.lockedRunKeys).containsExactly(SOCIETY_A + "|2025-04", SOCIETY_A + "|2025-04");
    }

    @Test
    @DisplayName("the lock and guard run only after authorization")
    void unauthorizedRunTakesNoLock() {
        billedSocietyA();
        fx.actingAs(MembershipRole.OWNER);

        assertThatThrownBy(() -> fx.service.generateForPeriod(APRIL)).isInstanceOf(AuthorizationException.class);
        assertThat(fx.lockedRunKeys).isEmpty();
    }

    @Test
    @DisplayName("a racing run that slips past the guard is still stopped by the unique-constraint backstop")
    void uniqueConstraintBackstop() {
        billedSocietyA();
        fx.service.generateForPeriod(APRIL);
        Map<UUID, Invoice> before = Map.copyOf(fx.invoiceStore);
        int lines = fx.lineStore.size();
        clearInvocations(fx.audit);
        fx.guardBlind = true;

        assertThatThrownBy(() -> fx.service.generateForPeriod(APRIL)).isInstanceOf(ConflictException.class);
        assertThat(fx.invoiceStore).isEqualTo(before);
        assertThat(fx.lineStore).hasSize(lines);
        verify(fx.audit, never()).record(any());
    }

    @Test
    @DisplayName("a billed period does not block another period of the same Society")
    void differentPeriodAllowed() {
        billedSocietyA();
        fx.service.generateForPeriod(APRIL);

        InvoiceRunResult may = fx.service.generateForPeriod(MAY);

        assertThat(may.outcome()).isEqualTo(InvoiceRunResult.Outcome.GENERATED);
        assertThat(may.invoiceCount()).isEqualTo(2);
        assertThat(fx.invoiceStore).hasSize(4);
    }

    @Test
    @DisplayName("a billed period of one Society does not block the same period of another Society")
    void differentSocietyUnaffected() {
        billedSocietyA();
        fx.service.generateForPeriod(APRIL);
        fx.flat(SOCIETY_B, "B-1", null);
        fx.version(fx.rule(SOCIETY_B, "Water"), ComputationType.FIXED_PER_UNIT, "250.00", JAN_1);
        fx.actingAs(MembershipRole.ACCOUNTANT, SOCIETY_B);

        InvoiceRunResult b = fx.service.generateForPeriod(APRIL);

        assertThat(b.outcome()).isEqualTo(InvoiceRunResult.Outcome.GENERATED);
        assertThat(b.invoiceCount()).isEqualTo(1);
        assertThat(b.totalAmount()).isEqualTo(new BigDecimal("250.00"));
        assertThat(fx.lockedRunKeys).containsExactly(SOCIETY_A + "|2025-04", SOCIETY_B + "|2025-04");
        assertThat(fx.invoiceStore.values()).filteredOn(i -> i.getSocietyId().equals(SOCIETY_A)).hasSize(2);
    }

    // ------------------------------------------------------------------ zero-flat run

    @Test
    @DisplayName("a no-applicable-flats run creates nothing, is audited, and does not block a later real run")
    void noApplicableRunDoesNotBlock() {
        fx.flat(SOCIETY_A, "A-101", null);

        InvoiceRunResult empty = fx.service.generateForPeriod(APRIL);

        assertThat(empty.outcome()).isEqualTo(InvoiceRunResult.Outcome.NO_APPLICABLE_FLATS);
        assertThat(empty.invoiceCount()).isZero();
        assertThat(empty.skippedFlats()).singleElement()
                .satisfies(s -> assertThat(s.reason()).isEqualTo(InvoiceRunResult.SkipReason.NO_CHARGE_RULE_IN_EFFECT));
        assertThat(fx.invoiceStore).isEmpty();
        assertThat(fx.lineStore).isEmpty();
        ArgumentCaptor<AuditEntry> audits = ArgumentCaptor.forClass(AuditEntry.class);
        verify(fx.audit).record(audits.capture());
        assertThat(audits.getValue().action()).isEqualTo("INVOICE_RUN_COMPLETED");
        assertThat(audits.getValue().afterSummary()).contains("\"outcome\":\"NO_APPLICABLE_FLATS\"")
                .contains("\"invoiceCount\":0");

        fx.version(fx.rule(SOCIETY_A, "Water"), ComputationType.FIXED_PER_UNIT, "300.00", JAN_1);
        InvoiceRunResult real = fx.service.generateForPeriod(APRIL);

        assertThat(real.outcome()).isEqualTo(InvoiceRunResult.Outcome.GENERATED);
        assertThat(real.invoiceCount()).isEqualTo(1);
    }

    // ------------------------------------------------------------------ no historical recalculation

    @Test
    @DisplayName("a version effective in P+1 leaves P's invoices unchanged and is used from P+1")
    void newVersionAppliesForwardOnly() {
        ChargeRule r = billedSocietyA();
        fx.service.generateForPeriod(APRIL);
        Map<UUID, InvoiceView> aprilBefore = views();

        ChargeRuleVersion v2 = fx.version(r, ComputationType.FIXED_PER_UNIT, "1200.00", LocalDate.of(2025, 5, 1));

        assertThat(views()).isEqualTo(aprilBefore); // amount, lines and rule snapshot untouched
        InvoiceRunResult may = fx.service.generateForPeriod(MAY);
        assertThat(may.totalAmount()).isEqualTo(new BigDecimal("2400.00"));
        assertThat(mayLines()).allSatisfy(l -> assertThat(l.ruleVersionId()).isEqualTo(v2.getId()));
        assertThat(views().entrySet()).filteredOn(e -> aprilBefore.containsKey(e.getKey()))
                .allSatisfy(e -> assertThat(e.getValue()).isEqualTo(aprilBefore.get(e.getKey())));
    }

    @Test
    @DisplayName("a backdated version never changes issued invoices and the billed period cannot be regenerated")
    void backdatedVersionDoesNotRecalculate() {
        ChargeRule r = billedSocietyA();
        fx.service.generateForPeriod(APRIL);
        Map<UUID, InvoiceView> aprilBefore = views();
        assertThat(aprilBefore.values()).allSatisfy(v -> assertThat(v.total()).isEqualTo(new BigDecimal("1000.00")));

        ChargeRuleVersion backdated = fx.version(r, ComputationType.FIXED_PER_UNIT, "1500.00",
                LocalDate.of(2025, 3, 1));

        assertThatThrownBy(() -> fx.service.generateForPeriod(APRIL)).isInstanceOf(ConflictException.class);
        assertThat(views()).isEqualTo(aprilBefore);
        assertThat(aprilBefore.values()).allSatisfy(v -> assertThat(v.ruleSnapshot().toString())
                .doesNotContain(backdated.getId().toString()));
        // An unbilled later period picks up the version in effect on its first day.
        assertThat(fx.service.generateForPeriod(MAY).totalAmount()).isEqualTo(new BigDecimal("3000.00"));
        assertThat(mayLines()).allSatisfy(l -> assertThat(l.ruleVersionId()).isEqualTo(backdated.getId()));
    }

    private Map<UUID, InvoiceView> views() {
        Map<UUID, InvoiceView> out = new LinkedHashMap<>();
        for (UUID id : List.copyOf(fx.invoiceStore.keySet())) {
            out.put(id, fx.service.getInvoice(id));
        }
        return out;
    }

    private List<InvoiceLineView> mayLines() {
        return fx.invoiceStore.values().stream()
                .filter(i -> i.getBillingPeriod().equals(MAY))
                .flatMap(i -> fx.service.getInvoice(i.getId()).lines().stream())
                .toList();
    }
}
